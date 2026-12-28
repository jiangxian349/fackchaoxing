use super::ApiFormat;
use crate::answer::Outcome;
use serde_json::Value;
use std::time::Duration;
use url::Url;

pub enum Auth<'a> {
    Bearer(&'a str),
    Anthropic(&'a str),
}
impl<'a> Auth<'a> {
    pub fn ai(format: ApiFormat, key: &'a str) -> Self {
        if format.protocol().anthropic_headers {
            Self::Anthropic(key)
        } else {
            Self::Bearer(key)
        }
    }
    pub fn headers(&self) -> Vec<(&'static str, String)> {
        match self {
            Self::Bearer("") => vec![],
            Self::Bearer(key) => vec![("Authorization", format!("Bearer {key}"))],
            Self::Anthropic(key) => {
                let mut h = vec![("anthropic-version", "2023-06-01".to_owned())];
                if !key.is_empty() {
                    h.push(("x-api-key", key.to_string()));
                }
                h
            }
        }
    }
}
pub trait Fetch {
    fn fetch(
        &self,
        target: Url,
        auth: Auth<'_>,
        body: Option<Value>,
        limit: Duration,
    ) -> Outcome<Value>;
}

fn transport_error(error: ureq::Error, fallback: &'static str) -> &'static str {
    match error {
        ureq::Error::Timeout(_) => "timeout",
        ureq::Error::Io(e) if e.kind() == std::io::ErrorKind::TimedOut => "timeout",
        _ => fallback,
    }
}

fn read_body(body: &mut ureq::Body) -> Outcome<Value> {
    let bytes = body
        .with_config()
        .limit(1024 * 1024)
        .read_to_vec()
        .map_err(|e| transport_error(e, "read"))?;
    serde_json::from_slice(&bytes).map_err(|_| "format")
}

pub struct Https;
impl Fetch for Https {
    fn fetch(
        &self,
        target: Url,
        auth: Auth<'_>,
        body: Option<Value>,
        limit: Duration,
    ) -> Outcome<Value> {
        if limit.is_zero() {
            return Err("timeout");
        }
        let builder = ureq::Agent::config_builder()
            .max_redirects(0)
            .https_only(true)
            .http_status_as_error(false)
            .timeout_global(Some(limit))
            .timeout_connect(Some(limit.min(Duration::from_secs(10))));
        // Only the desktop Rust unit-test executable knows about the local
        // fixture's temporary CA. Android builds always use standard WebPKI.
        #[cfg(all(test, not(target_os = "android")))]
        let builder = if target.host_str() == Some("127.0.0.1") {
            builder.proxy(None).tls_config(super::loopback::tls())
        } else {
            builder
        };
        let agent: ureq::Agent = builder.build().into();
        let mut result = if let Some(payload) = body {
            let mut req = agent
                .post(target.as_str())
                .header("Accept", "application/json");
            for (key, value) in auth.headers() {
                req = req.header(key, value);
            }
            req.send_json(&payload)
        } else {
            let mut req = agent
                .get(target.as_str())
                .header("Accept", "application/json");
            for (key, value) in auth.headers() {
                req = req.header(key, value);
            }
            req.call()
        }
        .map_err(|e| transport_error(e, "network"))?;
        match result.status().as_u16() {
            200..=299 => (),
            401 | 403 => return Err("access"),
            429 => return Err("rate"),
            300..=399 => return Err("redirect"),
            _ => return Err("server"),
        }
        read_body(result.body_mut())
    }
}

#[test]
fn body_timeout_is_distinct_from_read_failure() {
    use std::io::{self, ErrorKind};

    struct FailingReader(Option<io::Error>);
    impl io::Read for FailingReader {
        fn read(&mut self, _: &mut [u8]) -> io::Result<usize> {
            Err(self.0.take().unwrap())
        }
    }
    for (error, expected) in [
        (
            ureq::Error::Timeout(ureq::Timeout::RecvBody).into_io(),
            "timeout",
        ),
        (ErrorKind::TimedOut.into(), "timeout"),
        (ErrorKind::ConnectionReset.into(), "read"),
    ] {
        let mut body = ureq::Body::builder().reader(FailingReader(Some(error)));
        assert_eq!(read_body(&mut body), Err(expected));
    }
}
