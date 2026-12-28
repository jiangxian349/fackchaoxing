use cxstudy::answer::{Outcome, Page};
use cxstudy::client::{ai_body, endpoint, extract, Config};
use cxstudy::engine::{run_using, solve};
use serde_json::{json, Value};
mod support;
use support::Wire;

fn network(response: Outcome<Value>) -> Wire {
    Wire {
        fallback: Some(response),
        ..Wire::default()
    }
}
fn c() -> Config {
    Config {
        ai: true,
        api_key: "secret-test".into(),
        endpoint: "https://test.invalid/v1".into(),
        model: "demo".into(),
        ..Default::default()
    }
}
fn page(kind: &str) -> Page {
    let mut p:Page=serde_json::from_value(json!({"title":"测试专用记录第十二项","options":[{"key":"A","text":"春天"},{"key":"B","text":"夏季"},{"key":"C","text":"冬天"}],"kind":kind})).unwrap();
    p.validate().unwrap();
    p
}
fn blank(n: usize) -> Page {
    serde_json::from_value(json!({"kind":"fill","blanks":n,"title":"检验输出空格数量及内容"}))
        .unwrap()
}
#[test]
fn single_fullwidth_and_exact() {
    let q = page("single");
    for a in [
        "b",
        "Ｂ",
        "B. 夏季",
        "答案：B",
        "夏季",
        "{\"answers\":[\"B\"]}",
    ] {
        assert_eq!(q.decode(&json!(a)).unwrap().indices, [1])
    }
    for a in ["Ｂ,Ａ", "AB", "B. 春天", "冬", "", "A is probably correct"] {
        assert!(q.decode(&json!(a)).is_err())
    }
}
#[test]
fn multiple_exact_set() {
    let p = page("multiple");
    for a in [
        json!(["C", "A"]),
        json!("AC"),
        json!("c，a"),
        json!("春天、冬天"),
        json!({"answers":["A","C"]}),
    ] {
        assert_eq!(p.decode(&a).unwrap().indices, [0, 2])
    }
    assert!(p.decode(&json!("ABX")).is_err())
}
#[test]
fn judge_by_label_not_position() {
    let mut q = page("judge");
    q.options.truncate(2);
    q.options[0].text = "错误".into();
    q.options[1].text = "正确".into();
    for a in [json!(true), json!("是"), json!("√")] {
        assert_eq!(q.decode(&a).unwrap().indices, [1])
    }
    for a in [json!(false), json!("错"), json!("否")] {
        assert_eq!(q.decode(&a).unwrap().indices, [0])
    }
}
#[test]
fn dynamic_blanks_reject_partial() {
    for n in 1..=87 {
        let q = blank(n);
        let values: Vec<_> = (0..n).map(|k| format!("{k:02}.00")).collect();
        let a = q.decode(&json!({"answers":values})).unwrap();
        assert_eq!(a.values, values);
        assert!(q.decode(&json!(&values[..n - 1])).is_err());
    }
    assert!(blank(3).decode(&json!(["a", "", "c"])).is_err());
    assert_eq!(
        blank(2)
            .decode(&json!("有空格的值 01#12.00"))
            .unwrap()
            .values,
        ["有空格的值 01", "12.00"]
    );
}
#[test]
fn compatible_responses() {
    assert_eq!(
        extract(&json!({"choices":[{"message":{"content":"B"}}]})).unwrap(),
        "B"
    );
    assert_eq!(extract(&json!({"output":[{"type":"reasoning"},{"content":[{"type":"output_text","text":"C"}]}]})).unwrap(),"C");
    assert!(extract(&json!({"unexpected":"B"})).is_err());
}
#[test]
fn empty_placeholders_fall_through_to_answer_blocks() {
    let q = page("single");
    for top in [json!(null), json!(""), json!("  \n\t"), json!("A")] {
        let reply = json!({
            "choices":[{"message":{"content":[{"type":"reasoning","text":"C"},{"type":"text","text":" "}]}}],
            "output_text":top,
            "output":[{"type":"thinking","content":[{"type":"output_text","text":"C"}]},
                      {"type":"message","content":[{"type":"output_text","text":"B"}]}]
        });
        let wire = network(Ok(reply));
        assert_eq!(
            solve(&c(), &q, &wire).unwrap().indices,
            [if top == "A" { 0 } else { 1 }]
        );
        assert_eq!(wire.calls.borrow().len(), 1);
    }
    assert_eq!(
        extract(&json!({"choices":[{"message":{"content":""},"text":"B"}]})).unwrap(),
        "B"
    );
    assert_eq!(
        extract(
            &json!({"output_text":" ","output":[{"type":"reasoning","content":[{"type":"output_text","text":"C"}]}]})
        ),
        Err("format")
    );
}
#[test]
fn reject_unsafe_configuration() {
    for url in [
        "https://user:pass@fixture.invalid/api",
        "http://demo.invalid",
        "data:text/html,xxx",
        "https://example.invalid/#ignore",
    ] {
        assert!(endpoint(url).is_err())
    }
    let mut k = c();
    k.api_key = "line\nbreak".into();
    assert!(k.checked().is_err());
    let mut k = c();
    k.timeout = 0;
    assert!(k.checked().is_err());
    assert!(serde_json::from_value::<Config>(json!({"unknownFlag":true})).is_err())
}
#[test]
fn no_secrets_to_host_or_prompt() {
    let m = network(Err("network"));
    let status = run_using(&json!({"op":"status","config":c()}), &m);
    for s in ["secret-test", "demo", "test.invalid", "apiKey"] {
        assert!(!status.to_string().contains(s))
    }
    let q = page("single");
    assert!(!ai_body(&c(), &q)
        .unwrap()
        .to_string()
        .contains("secret-test"));
    let mut img = blank(2);
    img.images.push(cxstudy::answer::Picture {
        data: "data:image/jpeg;base64,AAAA".into(),
        option: String::new(),
    });
    assert!(!ai_body(&c(), &img).unwrap().to_string().contains("AAAA"));
    let mut s = c();
    s.vision = true;
    assert!(ai_body(&s, &img).is_err());
}
#[test]
fn each_request_uses_ai_even_on_repeat() {
    let wire = Wire::default();
    wire.replies
        .borrow_mut()
        .extend([Ok(json!({"answer":"B"})), Ok(json!({"answer":"C"}))]);
    let q = page("single");
    for index in [1, 2] {
        let response = run_using(
            &json!({"op":"resolve","id":"0037edcba0000000","page":q,"config":c()}),
            &wire,
        );
        assert_eq!(response["action"]["indices"], json!([index]));
        assert_eq!(response["id"], "0037edcba0000000");
    }
    let requests = wire.calls.borrow();
    assert_eq!(requests.len(), 2);
    assert!(requests
        .iter()
        .all(|req| req.headers == [("Authorization", "Bearer secret-test".into())]));
    assert!(requests
        .iter()
        .all(|r| r.url.as_str() == "https://test.invalid/v1/chat/completions"));
}
#[test]
fn unconfirmed_dispatch_respects_independent_settings() {
    let wire = network(Ok(json!({"answer":"B"})));
    for flags in 0..4 {
        let mut config = c();
        config.haptic = flags & 1 != 0;
        config.auto_next = flags & 2 != 0;
        let id = format!("dc0000000000000{flags}");
        let reply = run_using(
            &json!({"op":"resolve","id":id,"page":page("single"),"config":config}),
            &wire,
        );
        let mut effect = run_using(&json!({"op":"step","phase":"apply","signal":"sent"}), &wire);
        for _ in 0..12 {
            if effect["phase"] != "check" {
                break;
            }
            effect["op"] = json!("step");
            effect["signal"] = json!("wait");
            effect["haptic"] = reply["haptic"].clone();
            effect["next"] = reply["next"].clone();
            effect = run_using(&effect, &wire);
        }
        assert_eq!(effect["phase"], "commit");
        assert_eq!(effect["confirmed"], false);
        assert_eq!(effect["haptic"], config.haptic);
        assert_eq!(effect["next"], config.auto_next);
    }
}
#[test]
fn fill_does_not_turn_page() {
    let mut config = c();
    config.auto_next = true;
    let m = network(Ok(json!({"answers":["01","02"]})));
    let id = "bbbbbbbbbbbbbbbbbbba";
    let r = run_using(
        &json!({"op":"resolve","id":id,"config":config,"page":blank(2)}),
        &m,
    );
    assert_eq!(r["ok"], true);
    assert_eq!(r["haptic"], false);
    assert_eq!(r["next"], false);
}
#[test]
fn ai_sends_all_code_lines_and_dynamic_blanks() {
    let mut config = c();
    config.auto_next = true;
    for count in [1, 3, 5, 9, 23] {
        let mut q = blank(count);
        let title = format!(
            "仅供合成测试\ndef demo():\n    return read_value({})",
            vec!["_____"; count].join(", ")
        );
        q.title.clone_from(&title);
        let values: Vec<_> = (0..count).map(|n| format!("{n:02}")).collect();
        let body = json!({"answers":values}).to_string();
        let m = network(Ok(json!({"choices":[{"message":{"content":body}}]})));
        let id = format!("{:016x}", count + 456);
        let r = run_using(
            &json!({"op":"resolve","id":id,"config":config,"page":q}),
            &m,
        );
        assert_eq!(r["ok"], true);
        assert_eq!(r["action"]["values"], json!(values));
        assert_eq!(r["next"], false);
        let requests = m.calls.borrow();
        assert_eq!(requests.len(), 1);
        let msg = &requests[0].body.as_ref().unwrap()["messages"];
        let data: Value = serde_json::from_str(msg[1]["content"].as_str().unwrap()).unwrap();
        assert_eq!(data["title"], title);
        assert_eq!(data["blanks"], count);
        assert!(msg[0]["content"]
            .as_str()
            .unwrap()
            .contains(&format!("本题有 {count} 个空")));
    }
}

#[test]
fn empty_ai_result_is_distinct_from_bad_json_and_unmatched_choices() {
    let config = c();
    for (raw, code, kind) in [
        (json!({"answers":[]}), "ai_empty", "fill"),
        (
            json!({"choices":[{"message":{"content":"{\"answers\":[]}"}}]}),
            "ai_empty",
            "fill",
        ),
        (
            json!({"content":[{"type":"text","text":"[]"}]}),
            "ai_empty",
            "fill",
        ),
        (json!({"output_text":"{\"answer\":[]}"}), "ai_empty", "fill"),
        (json!({"data":{"other":1}}), "format", "fill"),
        (json!({"answers":["01","02"]}), "blank_count", "fill"),
        (json!({"answers":["A","B"]}), "no_match", "single"),
    ] {
        let m = network(Ok(raw));
        let q = if kind == "fill" { blank(5) } else { page(kind) };
        let id = "abcdeffedcba0001";
        let r = run_using(
            &json!({"op":"resolve","id":id,"config":config,"page":q}),
            &m,
        );
        assert_eq!(r, json!({"ok":false,"error":code}));
        assert_eq!(m.calls.borrow().len(), 1);
    }
    let m = network(Err("network"));
    for code in [
        "ai_empty",
        "no_match",
        "format",
        "blank_count",
        "missing_stem",
    ] {
        let n = run_using(&json!({"op":"notice","code":code}), &m);
        assert_eq!(n, json!({"ok":false, "error":"operation"}));
    }
    let missing = run_using(
        &json!({"op":"step","phase":"start","signal":"missing_stem"}),
        &m,
    );
    assert_eq!(missing["error"], "missing_stem");
    assert!(m.calls.borrow().is_empty());
}

#[test]
fn fixed_fill_check_never_sends_instructions_or_hits_other_services() {
    let mut config = c();
    config.enabled = false;
    config.instruction = "private-local-note".into();
    for (answer, expected) in [
        (json!(["01", "02", "03", "04", "05"]), None),
        (json!([]), Some("ai_empty")),
        (json!(["01"]), Some("blank_count")),
        (json!(["1", "2", "3", "4", "5"]), Some("fixture_mismatch")),
    ] {
        let m = network(Ok(json!({"answer":answer})));
        let r = run_using(&json!({"op":"probeFill","config":config}), &m);
        assert_eq!(r["ok"], expected.is_none());
        assert_eq!(r["error"].as_str(), expected);
        let requests = m.calls.borrow();
        assert_eq!(requests.len(), 1);
        assert!(requests[0]
            .url
            .as_str()
            .starts_with("https://test.invalid/"));
        let body = requests[0].body.as_ref().unwrap().to_string();
        assert!(!body.contains("private-local-note") && !body.contains("secret-test"));
        assert!(body.contains("格式自检"));
    }
}

#[test]
fn code_keeps_formatting() {
    let mut q = blank(2);
    q.title = "  测试程序的下列两处\n    return (____, ____)  ".into();
    q.validate().unwrap();
    assert_eq!(q.title, "测试程序的下列两处\n    return (____, ____)");
}
#[test]
fn error_and_offline_guards() {
    let m = network(Err("timeout"));
    let q = blank(2);
    assert_eq!(solve(&c(), &q, &m).err(), Some("timeout"));
    let mut off = c();
    off.enabled = false;
    assert_eq!(solve(&off, &q, &m).err(), Some("off"));
    assert_eq!(solve(&Config::default(), &q, &m).err(), Some("off"));
    assert_eq!(m.calls.borrow().len(), 1);
}
#[test]
fn volume_pairs() {
    let m = network(Err("network"));
    let mut hold = false;
    for (action, repeat, trigger, consume, active) in [
        (0, 0, true, true, true),
        (0, 1, false, true, true),
        (1, 0, false, true, false),
        (0, 0, true, true, true),
        (1, 0, false, true, true),
        (0, 0, false, false, false),
    ] {
        let r = run_using(
            &json!({"op":"gesture","code":24,"action":action,"repeat":repeat,"taken":hold,"enabled":true,"page":active}),
            &m,
        );
        assert_eq!(r["trigger"], trigger);
        assert_eq!(r["consume"], consume);
        hold = r["hold"].as_bool().unwrap();
    }
    assert_eq!(
        run_using(
            &json!({"op":"gesture","code":25,"action":0,"repeat":0,"page":true,"enabled":true}),
            &m
        )["consume"],
        false
    );
}
#[test]
fn repeated_choices_are_applied_once_in_page_order() {
    let q = page("multiple");
    for a in [json!("CACA"), json!("A,A,C,C"), json!(["c", "a", "a", "c"])] {
        assert_eq!(q.decode(&a).unwrap().indices, [0, 2]);
    }
    assert!(q.decode(&json!("AC1")).is_err());
}

#[test]
fn every_kind_decodes_through_the_engine() {
    let cases = [
        ("single", json!("A")),
        ("multiple", json!(["A", "C"])),
        ("judge", json!("B")),
        ("fill", json!(["01", "002"])),
        ("text", json!("hello")),
    ];
    for (name, value) in cases {
        let q = match name {
            "fill" => blank(2),
            "text" => {
                serde_json::from_value(json!({"title":"离线合成简答题测试用例","kind":"text"}))
                    .unwrap()
            }
            _ => page(name),
        };
        assert!(!q.kind.instruction().is_empty());
        let answer = q.decode(&value).unwrap();
        let action = run_using(
            &json!({"op":"selfTest","fixture":value,"page":q}),
            &Wire::default(),
        );
        assert_eq!(action["action"], json!(answer));
        assert_eq!(action["action"]["kind"], name);
    }
}

#[test]
fn legacy_settings_keep_ai_only_and_validate_other_fields() {
    let wire = Wire::default();
    let mut cfg = c();
    cfg.vision = true;
    cfg.haptic = false;
    cfg.timeout = 45;
    let mut old = json!(cfg);
    for (key, val) in [
        ("cache", json!(true)),
        ("autosave", json!(true)),
        ("remote", json!(true)),
        ("aiFirst", json!(false)),
        (
            "providers",
            json!([{"url":"https://retired.invalid","token":"obsolete"}]),
        ),
    ] {
        old[key] = val;
    }
    let saved = run_using(&json!({"op":"validate","config":old}), &wire);
    assert_eq!(saved["config"], json!(cfg));
    assert!(!saved.to_string().contains("obsolete"));
    old["unknownFlag"] = json!(true);
    assert_eq!(
        run_using(&json!({"op":"validate","config":old}), &wire)["error"],
        "config"
    );
    for op in ["providers", "finish", "clearPending"] {
        assert_eq!(run_using(&json!({"op":op}), &wire)["error"], "operation");
    }
    assert!(wire.calls.borrow().is_empty());
}
#[test]
fn disabled_ai_does_not_capture_keys_or_make_requests() {
    let wire = Wire::default();
    for (enabled, ai) in [(true, false), (false, true), (false, false), (true, true)] {
        let mut cfg = c();
        cfg.enabled = enabled;
        cfg.ai = ai;
        let state = run_using(&json!({"op":"status","config":cfg}), &wire);
        assert_eq!(
            state,
            json!({"ok":true,"enabled":enabled && ai,"vision":false,"diagnostics":false})
        );
        if !enabled || !ai {
            assert_eq!(solve(&cfg, &page("judge"), &wire).err(), Some("off"));
        }
    }
    assert!(wire.calls.borrow().is_empty());
}
