use crate::answer::Outcome;
use serde_json::Value;

fn block_text<'a>(blocks: impl Iterator<Item = &'a Value>) -> Option<Value> {
    let text: String = blocks.filter_map(|b| b["text"].as_str()).collect();
    (!text.trim().is_empty()).then_some(Value::String(text))
}

pub fn extract(raw: &Value) -> Outcome<Value> {
    for pointer in [
        "/choices/0/message/content",
        "/choices/0/text",
        "/output_text",
        "/data/answers",
        "/data/answer",
        "/data/0/answer",
        "/result/answer",
        "/answers",
        "/answer",
    ] {
        if let Some(value) = raw
            .pointer(pointer)
            .filter(|x| !x.is_null() && !x.as_str().is_some_and(|s| s.trim().is_empty()))
        {
            if let ("/choices/0/message/content", Some(blocks)) = (pointer, value.as_array()) {
                if let Some(text) =
                    block_text(blocks.iter().filter(|b| {
                        matches!(b["type"].as_str(), None | Some("text" | "output_text"))
                    }))
                {
                    return Ok(text);
                }
                continue;
            }
            return Ok(value.clone());
        }
    }
    if let Some(blocks) = raw["content"].as_array() {
        if let Some(text) = block_text(blocks.iter().filter(|b| b["type"] == "text")) {
            return Ok(text);
        }
    }
    if let Some(out) = raw["output"].as_array() {
        let blocks = out
            .iter()
            .filter(|v| !matches!(v["type"].as_str(), Some("thinking" | "reasoning")))
            .filter_map(|v| v["content"].as_array())
            .flatten()
            .filter(|b| b["type"] == "output_text");
        if let Some(text) = block_text(blocks) {
            return Ok(text);
        }
    }
    if let Some(a) = raw["data"].as_str() {
        return Ok(Value::String(a.to_string()));
    }
    if raw.is_string() || raw.is_array() {
        return Ok(raw.clone());
    }
    Err("format")
}
