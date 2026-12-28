use cxstudy::engine::dispatch;
use serde_json::{json, Value};
use std::{env, fs, path::Path};

fn call(message: Value) -> Value {
    let result: Value =
        serde_json::from_slice(&dispatch(&serde_json::to_vec(&message).unwrap())).unwrap();
    assert_eq!(result["ok"], true);
    result
}

fn main() {
    let phase = env::args().nth(1).unwrap();
    let dir = env::args_os().nth(2).unwrap();
    let root = Path::new(&dir);
    let path = root.join("synthetic.json");
    if phase == "original" {
        let mut config = call(json!({"op":"defaults"}))["config"].take();
        config["model"] = json!("fixture");
        config["endpoint"] = json!("https://offline.invalid/v1");
        config["apiKey"] = json!("synthetic-only");
        config["ai"] = json!(true);
        config["timeout"] = json!(42);
        config["remote"] = json!(true);
        config["providers"] = json!([{"url":"https://unused.invalid","token":"retired"}]);
        let checked = call(json!({"op":"validate","config":config}));
        fs::write(&path, serde_json::to_vec(&checked["config"]).unwrap()).unwrap();
        return;
    }
    let config: Value = serde_json::from_slice(&fs::read(&path).unwrap()).unwrap();
    let mut updated = call(json!({"op":"validate","config":config}))["config"].take();
    for key in [
        "model", "endpoint", "apiKey", "ai", "timeout", "enabled", "autoNext", "vision", "haptic",
    ] {
        assert_eq!(updated[key], config[key]);
    }
    if phase == "updated" {
        assert_eq!(config["remote"], true);
        for key in ["providers", "cache", "remote", "autosave", "aiFirst"] {
            assert!(updated.get(key).is_none());
        }
        updated["haptic"] = json!(false);
        fs::write(&path, serde_json::to_vec(&updated).unwrap()).unwrap();
    } else {
        assert_eq!(phase, "rollback");
        assert_eq!(updated["haptic"], false);
        assert_eq!(updated["remote"], false);
    }
}
