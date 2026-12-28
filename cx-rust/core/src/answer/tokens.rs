use super::{Kind, Outcome};
use serde_json::Value;

const MAX_ITEM: usize = 16 * 1024;
const MAX_ENVELOPE: usize = 1024 * 1024;

fn valid(s: &str) -> bool {
    if s.is_empty() || s.contains('\0') {
        return false;
    }
    let s = unwrap_text(s);
    !matches!(s, "无答案" | "不知道" | "无法确定")
        && !s.eq_ignore_ascii_case("null")
        && !s.eq_ignore_ascii_case("undefined")
}

fn unwrap_text(raw: &str) -> &str {
    let s = raw.trim().trim_matches('`').trim();
    let s = s.strip_prefix("json\n").unwrap_or(s).trim();
    for prefix in [
        "答案：",
        "答案:",
        "正确答案：",
        "正确答案:",
        "Answer:",
        "answer:",
    ] {
        if let Some(rest) = s.strip_prefix(prefix) {
            return rest.trim();
        }
    }
    s
}

fn atom(v: &Value) -> Outcome<&str> {
    let s = match v {
        Value::String(s) => s.trim(),
        Value::Bool(true) => "true",
        Value::Bool(false) => "false",
        Value::Number(n) => n.as_str(),
        _ => return Err("format"),
    };
    (s.len() <= MAX_ITEM && valid(s))
        .then_some(s)
        .ok_or("format")
}

fn payload(v: &Value) -> &Value {
    v.get("answers").or_else(|| v.get("answer")).unwrap_or(v)
}

fn items(v: &Value) -> Outcome<Vec<String>> {
    let entries = v.as_array().map_or(std::slice::from_ref(v), Vec::as_slice);
    if entries.is_empty() {
        return Err("empty");
    }
    entries.iter().map(|v| atom(v).map(str::to_owned)).collect()
}

fn structured(s: &str) -> Option<Outcome<Vec<String>>> {
    if !s.starts_with(['[', '{']) {
        return None;
    }
    if s.len() > MAX_ENVELOPE {
        return Some(Err("format"));
    }
    let value = serde_json::from_str::<Value>(s).ok()?;
    let inner = payload(&value);
    (!inner.is_object()).then(|| items(inner))
}

pub(super) fn tokens(v: &Value, kind: Kind, n: usize) -> Outcome<Vec<String>> {
    let v = payload(v);
    let Some(raw) = v.as_str() else {
        return items(v);
    };
    let s = unwrap_text(raw);
    if let Some(result) = structured(s) {
        return result;
    }
    if s.len() > MAX_ITEM || !valid(s) {
        return Err("format");
    }
    if kind == Kind::Fill && n > 1 {
        for delimiter in ["\n", "###", "#", "|", "；", ";"] {
            let entries = s.split(delimiter).map(str::trim);
            if entries.clone().count() == n && entries.clone().all(valid) {
                return Ok(entries.map(str::to_owned).collect());
            }
        }
        return Err("blank_count");
    }
    Ok(vec![s.to_owned()])
}
