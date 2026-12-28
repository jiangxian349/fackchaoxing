//! Stable JNI JSON commands. Business logic belongs in the feature modules.
use crate::answer::{Answer, Kind, Outcome, Page};
use crate::client::{ai_route, list_models, Config, Fetch, Https};
use serde::Deserialize;
use serde_json::{json, Value};

fn key(input: &Value) -> Outcome<String> {
    let id = input["id"].as_str().ok_or("request")?;
    if !(16..=72).contains(&id.len()) || !id.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-') {
        return Err("request");
    }
    Ok(id.to_owned())
}
fn describe(answer: &Answer, c: &Config) -> Value {
    let pick = !answer.indices.is_empty();
    json!({"ok":true,"action":answer,"haptic":pick && c.haptic,"next":pick && c.auto_next})
}
fn parse_page(raw: &Value) -> Outcome<Page> {
    let mut q = Page::deserialize(raw).map_err(|_| "question")?;
    q.validate()?;
    Ok(q)
}
fn parse_config(input: &Value) -> Outcome<Config> {
    let value = &input["config"];
    // Only migrate settings on load/validation. Never retain retired credentials.
    let config = if input["op"] == "validate" {
        let mut settings = value.as_object().ok_or("config")?.clone();
        for old in ["cache", "autosave", "remote", "providers", "aiFirst"] {
            settings.remove(old);
        }
        serde_json::from_value(Value::Object(settings))
    } else {
        Config::deserialize(value)
    };
    config.map_err(|_| "config")?.checked()
}
pub fn solve(c: &Config, page: &Page, io: &dyn Fetch) -> Outcome<Answer> {
    if !c.enabled || !c.ai {
        return Err("off");
    }
    crate::client::request_answer(c, page, io).map_err(|err| {
        if err == "empty" {
            "ai_empty"
        } else {
            err
        }
    })
}
fn probe(mut c: Config, fill: bool, io: &dyn Fetch) -> Outcome<Value> {
    if !c.ai {
        return Err("ai_config");
    }
    // This explicit test is independent of the hardware-key switch.
    c.enabled = true;
    c.instruction.clear();

    let expected: &[&str] = if fill {
        &["01", "02", "03", "04", "05"]
    } else {
        &["17"]
    };
    let page = Page {
        title: if fill {
            "格式自检。把一、二、三、四、五按顺序写为两位阿拉伯数字，每空仅填两位数字，保留前导零。\n第一组：____、____、____\n第二组：____、____".into()
        } else {
            "仅用于测试输出格式。返回字符串 17。".into()
        },
        kind: if fill { Kind::Fill } else { Kind::Text },
        options: vec![],
        blanks: if fill { expected.len() } else { 0 },
        images: vec![],
    };
    let ans = solve(&c, &page, io)?;
    if ans.values != expected {
        return Err(if fill { "fixture_mismatch" } else { "format" });
    }
    Ok(json!({"ok":true}))
}

fn command(input: &Value, io: &dyn Fetch) -> Outcome<Value> {
    let op = input["op"].as_str().ok_or("operation")?;
    match op {
        "defaults" => Ok(json!({"ok":true,"config":Config::default()})),
        "validate" => Ok(json!({"ok":true,"config":parse_config(input)?})),
        "status" => Ok(parse_config(input)?.public()),
        "models" => Ok(json!({"ok":true,"models":list_models(&parse_config(input)?,io)?})),
        "route" => {
            let (mut url, format) = ai_route(&parse_config(input)?)?;
            url.set_query(None);
            Ok(json!({"ok":true,"endpoint":url.as_str(),"format":format}))
        }
        "resolve" => {
            let c = parse_config(input)?;
            let page = parse_page(&input["page"])?;
            let id = key(input)?;
            let answer = solve(&c, &page, io)?;
            let mut result = describe(&answer, &c);
            result["id"] = Value::String(id);
            Ok(result)
        }
        "selfTest" => {
            let page = parse_page(&input["page"])?;
            Ok(describe(
                &page.decode(&input["fixture"])?,
                &Config::default(),
            ))
        }
        "probe" | "probeFill" => probe(parse_config(input)?, op == "probeFill", io),
        "gesture" => Ok(crate::session::gesture(input)),
        "origin" => Ok(crate::session::origin(input)),
        "step" => crate::session::step(input),
        _ => Err("operation"),
    }
}

pub fn run_using(input: &Value, io: &dyn Fetch) -> Value {
    command(input, io).unwrap_or_else(|code| json!({"ok":false,"error":code}))
}
pub fn dispatch(data: &[u8]) -> Vec<u8> {
    let message = if data.len() > 900_000 {
        json!({"ok":false,"error":"length"})
    } else {
        match serde_json::from_slice(data) {
            Ok(input) => run_using(&input, &Https),
            Err(_) => json!({"ok":false,"error":"format"}),
        }
    };
    message.to_string().into_bytes()
}
