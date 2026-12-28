use super::{ApiFormat, Auth, Config, Fetch};
use crate::answer::Outcome;
use serde_json::Value;
use std::collections::BTreeSet;
use std::time::{Duration, Instant};
use url::Url;

pub fn endpoint(s: &str) -> Outcome<Url> {
    if s.len() > 2048 || s.chars().any(char::is_control) || s.contains('\\') {
        return Err("url");
    }
    let url = Url::parse(s.trim()).map_err(|_| "url")?;
    if url.scheme() != "https"
        || !url.username().is_empty()
        || url.password().is_some()
        || url.host_str().is_none()
        || url.fragment().is_some()
    {
        return Err("url");
    }
    Ok(url)
}

/// Shared by the on-screen preview, lookup, explicit probe and request.
/// Route selection uses only host and path:
/// a query parameter must never be able to select the authentication scheme.
pub fn ai_route(c: &Config) -> Outcome<(Url, ApiFormat)> {
    let mut url = endpoint(&c.endpoint)?;
    let path = url.path().trim_end_matches('/').to_owned();
    let lower = path.to_ascii_lowercase();
    let host = url.host_str().unwrap_or_default();
    let format = match c.api_format {
        ApiFormat::Auto
            if host == "anthropic.com"
                || host.ends_with(".anthropic.com")
                || lower.contains(ApiFormat::Anthropic.protocol().suffix)
                || lower.contains("/anthropic") =>
        {
            ApiFormat::Anthropic
        }
        ApiFormat::Auto if lower.contains(ApiFormat::Responses.protocol().suffix) => {
            ApiFormat::Responses
        }
        ApiFormat::Auto => ApiFormat::Openai,
        explicit => explicit,
    };
    let complete = [
        ApiFormat::Openai,
        ApiFormat::Anthropic,
        ApiFormat::Responses,
    ]
    .iter()
    .any(|part| lower.contains(part.protocol().suffix));
    if c.api_full_url || complete {
        url.set_path(&path);
    } else {
        let suffix = format.protocol().suffix;
        let version = if lower.ends_with("/v1") { "" } else { "/v1" };
        url.set_path(&format!("{path}{version}{suffix}"));
    }
    Ok((url, format))
}

/// Model discovery stays on the endpoint's origin. Remove a completion suffix
/// and a trailing version before trying the list paths used by the old client.
pub fn model_routes(url: &Url) -> Vec<Url> {
    let mut base = url.path().trim_end_matches('/');
    let normalized = base.to_ascii_lowercase();
    for suffix in [
        ApiFormat::Openai.protocol().suffix,
        "/completions",
        ApiFormat::Anthropic.protocol().suffix,
        ApiFormat::Responses.protocol().suffix,
    ] {
        if let Some(i) = normalized.rfind(suffix) {
            base = base[..i].trim_end_matches('/');
            break;
        }
    }
    if base.to_ascii_lowercase().ends_with("/v1") {
        base = &base[..base.len() - 3];
    }
    let mut routes = vec![];
    let mut add = |prefix: &str, suffix: &str| {
        let mut uri = url.clone();
        uri.set_path(&format!("{prefix}{suffix}"));
        if uri.origin() == url.origin() && !routes.contains(&uri) {
            routes.push(uri);
        }
    };
    add(base, "/v1/models");
    if let Some((prefix, _)) = base.rsplit_once("/anthropic") {
        add(prefix, "/v1/models");
    }
    if let Some((prefix, _)) = base.rsplit_once("/v1") {
        add(prefix, "/models");
    }
    routes
}

fn model_names(raw: &Value) -> Outcome<Vec<String>> {
    let data = raw.get("data").unwrap_or(raw).as_array().ok_or("models")?;
    let mut ids = BTreeSet::new();
    for entry in data {
        let id = entry["id"]
            .as_str()
            .filter(|v| !v.trim().is_empty())
            .or_else(|| entry["name"].as_str())
            .or_else(|| entry.as_str());
        if let Some(id) = id
            .map(str::trim)
            .filter(|v| !v.is_empty() && v.len() <= 192 && !v.chars().any(char::is_control))
        {
            ids.insert(id.to_owned());
            if ids.len() >= 1000 {
                break;
            }
        }
    }
    if ids.is_empty() {
        return Err("models");
    }
    Ok(ids.into_iter().collect())
}

pub fn list_models(c: &Config, io: &dyn Fetch) -> Outcome<Vec<String>> {
    let (endpoint, format) = ai_route(c)?;
    let start = Instant::now();
    let mut last = "models";
    for target in model_routes(&endpoint) {
        let remaining = Duration::from_secs(c.timeout.min(18)).saturating_sub(start.elapsed());
        match io
            .fetch(target, Auth::ai(format, &c.api_key), None, remaining)
            .and_then(|raw| model_names(&raw))
        {
            Ok(names) => return Ok(names),
            Err(code @ ("server" | "models" | "format")) => last = code,
            Err(code) => return Err(code),
        }
    }
    Err(last)
}
