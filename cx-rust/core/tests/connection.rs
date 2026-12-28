use cxstudy::answer::Page;
use cxstudy::client::{ai_body, ai_route, extract, model_routes, ApiFormat, Config, Effort};
use cxstudy::engine::run_using;
use serde_json::json;
mod support;
use support::Wire;

fn config(address: &str, api_format: ApiFormat) -> Config {
    Config {
        api_format,
        endpoint: address.to_string(),
        model: "mock-only".to_owned(),
        api_key: "demo-token".to_owned(),
        ai: true,
        ..Config::default()
    }
}

#[test]
fn base_prefix_version_and_known_urls() {
    use ApiFormat::*;
    for (base, selected, expected, fmt) in [
        ("https://unit.invalid", Auto, "/v1/chat/completions", Openai),
        (
            "https://unit.invalid/",
            Anthropic,
            "/v1/messages",
            Anthropic,
        ),
        (
            "https://unit.invalid/prefix///",
            Responses,
            "/prefix/v1/responses",
            Responses,
        ),
        (
            "https://unit.invalid/anthropic",
            Auto,
            "/anthropic/v1/messages",
            Anthropic,
        ),
        ("https://api.anthropic.com", Auto, "/v1/messages", Anthropic),
        (
            "https://unit.invalid/v1/",
            Auto,
            "/v1/chat/completions",
            Openai,
        ),
        (
            "https://unit.invalid/v1/chat/completions///",
            Auto,
            "/v1/chat/completions",
            Openai,
        ),
        (
            "https://unit.invalid/prefix/V1/",
            Responses,
            "/prefix/V1/responses",
            Responses,
        ),
        (
            "https://unit.invalid/custom/responses",
            Auto,
            "/custom/responses",
            Responses,
        ),
        (
            "https://unit.invalid/v1/messages",
            Auto,
            "/v1/messages",
            Anthropic,
        ),
        (
            "https://unit.invalid/v1/messages",
            Openai,
            "/v1/messages",
            Openai,
        ),
        (
            "https://unit.invalid/v1?redirect=/messages",
            Auto,
            "/v1/chat/completions",
            Openai,
        ),
        (
            "https://anthropic.com.invalid",
            Auto,
            "/v1/chat/completions",
            Openai,
        ),
    ] {
        let (url, chosen) = ai_route(&config(base, selected)).unwrap();
        assert_eq!((url.path(), chosen), (expected, fmt), "{base}");
    }
}
#[test]
fn custom_path_and_preview_do_not_expose_query_or_secret() {
    let mut c = config(
        "https://unit.invalid/rpc?name=private",
        ApiFormat::Responses,
    );
    c.api_full_url = true;
    let (url, fmt) = ai_route(&c).unwrap();
    assert_eq!(url.as_str(), c.endpoint);
    assert_eq!(fmt, ApiFormat::Responses);
    let wire = Wire::default();
    let output = run_using(&json!({"op":"route","config":c}), &wire);
    assert_eq!(
        output,
        json!({"ok":true,"endpoint":"https://unit.invalid/rpc","format":"responses"})
    );
    assert!(wire.calls.borrow().is_empty());
}
#[test]
fn explicit_probe_uses_same_routing_and_ignores_master_switch() {
    for (format, output, path, field, header) in [
        (
            ApiFormat::Openai,
            json!({"choices":[{"message":{"content":"17"}}]}),
            "/v1/chat/completions",
            "messages",
            "Authorization",
        ),
        (
            ApiFormat::Responses,
            json!({"output":[{"type":"message","content":[{"type":"output_text","text":"17"}]}]}),
            "/v1/responses",
            "input",
            "Authorization",
        ),
        (
            ApiFormat::Anthropic,
            json!({"content":[{"type":"thinking","text":"99"},{"type":"text","text":"17"}]}),
            "/v1/messages",
            "messages",
            "x-api-key",
        ),
    ] {
        let mut c = config("https://unit.invalid", format);
        c.enabled = false;
        c.instruction = "never include this in connection tests".into();
        let wire = Wire::default();
        wire.replies.borrow_mut().push(Ok(output));
        assert_eq!(
            run_using(&json!({"op":"probe","config":c}), &wire),
            json!({"ok":true})
        );
        let calls = wire.calls.borrow();
        assert_eq!(calls.len(), 1);
        let req = &calls[0];
        assert_eq!(req.url.path(), path);
        let body = req.body.as_ref().unwrap();
        assert!(body[field].is_array());
        for bad in [&c.instruction, &c.api_key] {
            assert!(!body.to_string().contains(bad));
        }
        let ant = format == ApiFormat::Anthropic;
        assert!(req.headers.contains(&(
            header,
            if ant {
                "demo-token".into()
            } else {
                "Bearer demo-token".into()
            }
        )));
        assert_eq!(
            req.headers
                .contains(&("anthropic-version", "2023-06-01".into())),
            ant
        );
        assert_eq!(req.headers.len(), if ant { 2 } else { 1 });
    }
}

#[test]
fn reasoning_and_image_formats() {
    let img = "data:image/png;base64,iVBORw0KGgo=";
    let p: Page = serde_json::from_value(
        json!({"kind":"fill","title":"无网络接口测试用例","blanks":1,"images":[{"data":img}]}),
    )
    .unwrap();
    let mut c = config("https://unit.invalid", ApiFormat::Anthropic);
    c.vision = true;
    for (mode, count) in [
        (Effort::Minimal, 1024),
        (Effort::Low, 2048),
        (Effort::Medium, 4096),
        (Effort::High, 8192),
        (Effort::Xhigh, 12288),
        (Effort::Max, 16384),
    ] {
        c.thinking_effort = mode;
        let data = ai_body(&c, &p).unwrap();
        assert_eq!(data["thinking"]["budget_tokens"], count);
        assert_eq!(data["max_tokens"], 4096.max(count + 2048));
        assert_eq!(
            data["messages"][0]["content"][0]["source"],
            json!({"type":"base64","media_type":"image/png","data":"iVBORw0KGgo="})
        );
    }
    c.thinking_effort = Effort::Off;
    assert_eq!(ai_body(&c, &p).unwrap()["thinking"]["type"], "disabled");
    c.api_format = ApiFormat::Responses;
    let data = ai_body(&c, &p).unwrap();
    assert_eq!(data["reasoning"]["effort"], "none");
    assert_eq!(data["input"][0]["content"][1]["image_url"], img);
    c.api_format = ApiFormat::Openai;
    let data = ai_body(&c, &p).unwrap();
    assert_eq!(data["reasoning_effort"], "none");
    assert_eq!(data["messages"][1]["content"][1]["image_url"]["url"], img);
    c.thinking_effort = Effort::Auto;
    assert!(!ai_body(&c, &p)
        .unwrap()
        .to_string()
        .contains("reasoning_effort"));
}

#[test]
fn pictures_keep_their_owners_across_protocols() {
    let png = "data:image/png;base64,iVBORw0KGgo=";
    let jpeg = "data:image/jpeg;base64,/9j/";
    let mut p: Page = serde_json::from_value(json!({
        "kind":"single","title":"选图","options":[{"key":"A","text":""},{"key":"B","text":""}],
        "images":[{"data":png},{"data":jpeg,"option":"B"}]
    }))
    .unwrap();
    p.validate().unwrap();
    let mut c = config("https://unit.invalid", ApiFormat::Openai);
    for format in [
        ApiFormat::Openai,
        ApiFormat::Responses,
        ApiFormat::Anthropic,
    ] {
        c.api_format = format;
        c.vision = false;
        let off = ai_body(&c, &p).unwrap().to_string();
        assert!(!off.contains("imageOrder") && !off.contains("iVBOR") && !off.contains("/9j/"));
        c.vision = true;
        let body = ai_body(&c, &p).unwrap();
        let text = match format {
            ApiFormat::Anthropic => {
                let blocks = &body["messages"][0]["content"];
                assert_eq!(blocks[0]["source"]["data"], "iVBORw0KGgo=");
                assert_eq!(blocks[1]["source"]["data"], "/9j/");
                &blocks[2]["text"]
            }
            ApiFormat::Responses => {
                let blocks = &body["input"][0]["content"];
                assert_eq!(blocks[1]["image_url"], png);
                assert_eq!(blocks[2]["image_url"], jpeg);
                &blocks[0]["text"]
            }
            _ => {
                let blocks = &body["messages"][1]["content"];
                assert_eq!(blocks[1]["image_url"]["url"], png);
                assert_eq!(blocks[2]["image_url"]["url"], jpeg);
                &blocks[0]["text"]
            }
        };
        let data: serde_json::Value = serde_json::from_str(text.as_str().unwrap()).unwrap();
        assert_eq!(data["imageOrder"], json!(["题干", "选项 B"]));
        assert!(data.get("images").is_none());
    }
    p.images[1].option = "C".into();
    assert_eq!(p.validate(), Err("image"));
    p.images = vec![p.images[0].clone(); 5];
    assert_eq!(ai_body(&c, &p), Err("image"));
    p.images.truncate(4);
    p.validate().unwrap();
    p.images[0].data = "x".repeat(289_999);
    assert_eq!(p.validate(), Err("image"));
}

#[test]
fn skip_non_answer_blocks() {
    for raw in [
        json!({"content":[{"type":"thinking","text":"X"},{"type":"text","text":"A"}]}),
        json!({"choices":[{"message":{"content":[{"type":"reasoning","text":"X"},{"type":"text","text":"A"}]}}]}),
        json!({"output":[{"type":"reasoning","content":[{"type":"output_text","text":"X"}]},{"type":"message","content":[{"type":"output_text","text":"A"}]}]}),
    ] {
        assert_eq!(extract(&raw).unwrap(), "A");
    }
    assert!(extract(&json!({"content":[{"type":"thinking","text":"X"}]})).is_err());
}

#[test]
fn model_discovery_is_a_bounded_same_origin_get() {
    let mut c = config(
        "https://unit.invalid/gateway/anthropic/v1/messages",
        ApiFormat::Auto,
    );
    c.ai = false;
    c.model.clear();
    let routes = model_routes(&ai_route(&c).unwrap().0);
    assert_eq!(
        routes.iter().map(|u| u.as_str()).collect::<Vec<_>>(),
        [
            "https://unit.invalid/gateway/anthropic/v1/models",
            "https://unit.invalid/gateway/v1/models"
        ]
    );
    let wire = Wire::default();
    wire.replies.borrow_mut().extend([
        Err("server"),
        Ok(json!({"data":[{"name":"beta"},{"id":"z"},{"id":"beta"},{"id":"\n"}]})),
    ]);
    let reply = run_using(&json!({"op":"models","config":c}), &wire);
    assert_eq!(reply, json!({"ok":true,"models":["beta","z"]}));
    let calls = wire.calls.borrow();
    assert_eq!(calls.len(), 2);
    for (call, expected) in calls.iter().zip(routes) {
        assert_eq!(call.url, expected);
        assert!(call.body.is_none());
        assert!(call.headers.iter().any(|h| h.0 == "x-api-key"));
    }
}
#[test]
fn failed_auth_stops_model_retry() {
    let wire = Wire::default();
    wire.replies.borrow_mut().push(Err("access"));
    let c = config("https://unit.invalid/anthropic", ApiFormat::Auto);
    assert_eq!(
        run_using(&json!({"op":"models","config":c}), &wire)["error"],
        "access"
    );
    assert_eq!(wire.calls.borrow().len(), 1);
}

#[test]
fn older_preview_config_remains_readable_and_bad_modes_fail() {
    let wire = Wire::default();
    let c = json!({"endpoint":"https://unit.invalid/v1","model":"local","ai":true,"enabled":false});
    let saved = run_using(&json!({"op":"validate","config":c}), &wire);
    assert_eq!(saved["config"]["apiFormat"], "auto");
    assert_eq!(saved["config"]["thinkingEffort"], "auto");
    assert_eq!(saved["config"]["enabled"], false);
    for raw in [
        json!({"apiFormat":"xyz"}),
        json!({"thinkingEffort":"unknown"}),
        json!({"apiFullUrl":"yes"}),
    ] {
        assert_eq!(
            run_using(&json!({"op":"validate","config":raw}), &wire)["ok"],
            false
        );
    }
    assert!(wire.calls.borrow().is_empty());
}
