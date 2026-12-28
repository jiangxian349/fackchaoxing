use super::*;
use crate::engine::run_using;
use serde_json::json;
use ureq::tls::{Certificate, RootCerts, TlsConfig};

pub(super) fn tls() -> TlsConfig {
    let root = std::fs::read(std::env::var("CX_FIXTURE_CA").unwrap()).unwrap();
    let cert = Certificate::from_pem(&root).unwrap();
    TlsConfig::builder()
        .root_certs(RootCerts::new_with_certs(&[cert]))
        .build()
}

#[test]
#[ignore = "Run via scripts/check_https.py with an ephemeral loopback TLS server"]
fn https_requests() {
    let port: u16 = std::env::var("CX_FIXTURE_PORT").unwrap().parse().unwrap();
    let address = format!("https://127.0.0.1:{port}/relay");
    for format in [
        ApiFormat::Openai,
        ApiFormat::Anthropic,
        ApiFormat::Responses,
    ] {
        let mut c = Config {
            api_format: format,
            endpoint: address.clone(),
            timeout: 5,
            ai: true,
            enabled: false,
            api_key: "fixture-only".into(),
            model: "fixture".into(),
            ..Config::default()
        };
        for op in ["models", "probe", "probeFill"] {
            let output = run_using(&json!({"op":op,"config":c}), &Https);
            assert_eq!(output["ok"], true, "{op} {format:?}: {output}");
            if op == "models" {
                assert_eq!(output["models"], json!(["fixture"]));
            }
        }
        let mut cfg = c.clone();
        cfg.enabled = true;
        let r = run_using(
            &json!({
                "op":"resolve","id":"0037edcba0000000","config":cfg,
                "page":{"kind":"fill","blanks":5,
                    "title":"Offline program\ndef fixture():\n    return (____, ____, ____, ____, ____)"},
            }),
            &Https,
        );
        assert_eq!(r, json!({"ok":false,"error":"ai_empty"}));
        c.api_full_url = true;
        if format == ApiFormat::Openai {
            for (path, error) in [
                ("denied", "access"),
                ("slowdown", "rate"),
                ("jump", "redirect"),
                ("down", "server"),
                ("invalid", "format"),
                ("large", "read"),
            ] {
                c.endpoint = format!("{address}/{path}");
                let output = run_using(&json!({"op":"probe","config":c}), &Https);
                assert_eq!(output, json!({"ok":false,"error":error}), "{path}");
            }
        }
    }
}
