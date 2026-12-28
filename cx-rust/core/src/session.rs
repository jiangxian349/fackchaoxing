//! Pure policy for Android callbacks. The platform owns View lifetimes, schedules
//! timers and checks document identity. Only this reducer can request a commit.
use crate::answer::Outcome;
use serde_json::{json, Value};
use url::Url;

fn trusted_page(url: &str) -> bool {
    // Do not expand this into a substring match. The app opens third-party sites too.
    if url.len() > 65_536 || url.chars().any(char::is_control) || url.contains('\\') {
        return false;
    }
    let Ok(url) = Url::parse(url) else {
        return false;
    };
    url.scheme() == "https"
        && url.username().is_empty()
        && url.password().is_none()
        && url.port().is_none()
        && url
            .host_str()
            .is_some_and(|s| s == "chaoxing.com" || s.ends_with(".chaoxing.com"))
}

pub fn gesture(input: &Value) -> Value {
    let is_up_key = input["code"] == 24;
    let in_page = input["page"] == true && input["enabled"] == true;
    let taken = input["taken"] == true;
    let first = input["action"] == 0 && input["repeat"] == 0;
    let end = input["action"] == 1;
    let trigger = first && in_page && is_up_key && !taken;
    let consume = is_up_key && (trigger || taken);
    json!({"ok":true,"consume":consume,"trigger":trigger,"hold":if is_up_key{consume&&!end}else{taken}})
}

pub fn origin(input: &Value) -> Value {
    json!({"ok":true,"allow":input["url"].as_str().is_some_and(trusted_page)})
}

// Multi-select fallback is sample 8 (3295 ms). Observe for at least
// one more second after that click, even if it responds immediately.
const DELAYS_MS: [u32; 11] = [90, 160, 245, 350, 500, 650, 650, 650, 350, 650, 650];
const NORMAL_CHECKS: usize = 6;
const COVER_DELAYS_MS: [u32; 5] = [150, 250, 400, 600, 800];

fn check_after(attempt: usize, stable: bool, advanced: u64) -> Outcome<Value> {
    let delay = DELAYS_MS.get(attempt).ok_or("unconfirmed")?;
    Ok(
        json!({"ok":true,"phase":"check","attempt":attempt+1,"stable":stable,
        "advanced":advanced,"delay":delay}),
    )
}

pub fn step(input: &Value) -> Outcome<Value> {
    let phase = input["phase"].as_str().ok_or("phase")?;
    let signal = input["signal"].as_str().unwrap_or("");
    match phase {
        "start" if signal == "ready" => Ok(json!({"ok":true,"phase":"resolve"})),
        // Only the pre-dispatch loading-cover check can schedule another
        // apply. Reuse the resolved answer, never issue another request.
        "apply" if signal == "option_wait" => {
            let retry = match input.get("retry") {
                None => 0,
                Some(n) => usize::try_from(n.as_u64().ok_or("phase")?).map_err(|_| "phase")?,
            };
            let delay = COVER_DELAYS_MS.get(retry).ok_or("option_blocked")?;
            Ok(json!({"ok":true,"phase":"apply","retry":retry+1,"delay":delay}))
        }
        "apply" if matches!(signal, "sent" | "option_touch") => check_after(0, false, 0),
        "check"
            if matches!(
                signal,
                "confirmed" | "wait" | "option_click" | "option_next"
            ) =>
        {
            let limit = if input["multiple"] == true {
                DELAYS_MS.len()
            } else {
                NORMAL_CHECKS
            };
            let attempt = input["attempt"]
                .as_u64()
                .filter(|n| (1..=limit as u64).contains(n))
                .ok_or("phase")? as usize;
            let advanced = input["advanced"].as_u64().unwrap_or(0);
            // Page validation limits a question to 100 options. Each new
            // toggle gets its own verification window, never a new AI call.
            if signal == "option_next" {
                if advanced >= (crate::answer::MAX_OPTIONS - 1) as u64 {
                    return Err("unconfirmed");
                }
                return check_after(0, false, advanced + 1);
            }
            let stable = signal == "confirmed";
            let confirmed = attempt > 1 && stable && input["stable"] == true;
            // Only a dispatched action reaches check. Readback can finish
            // observation early without governing the configured effects.
            if confirmed || attempt == limit {
                Ok(
                    json!({"ok":true,"phase":"commit","confirmed":confirmed,"haptic":input["haptic"]==true,
                    "next":input["next"]==true, "delay":260}),
                )
            } else {
                check_after(attempt, stable, advanced)
            }
        }
        _ => Err(match signal {
            "same" => "same",
            "paper" => "paper",
            "covered" => "covered",
            "stale" => "stale",
            "filldraft" => "filldraft",
            "fillreadonly" => "fillreadonly",
            "fillcount" => "blank_count",
            "question" | "options" => "question",
            "missing_stem" => "missing_stem",
            "unavailable" => "unavailable",
            s if s.starts_with("fill") => "fillbinding",
            _ => "invalid",
        }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn pages_are_scoped_to_the_service() {
        for url in [
            "https://example.chaoxing.com/path?q=a",
            "https://chaoxing.com/",
        ] {
            assert!(trusted_page(url));
        }
        for url in [
            "https://chaoxing.com.example.org",
            "https://notchaoxing.com",
            "http://chaoxing.com",
            "file:///sdcard",
            "https://user@chaoxing.com",
            "https://chaoxing.com:55555",
            "https://chaoxing.com\\@x.invalid",
        ] {
            assert!(!trusted_page(url));
        }
    }
    #[test]
    fn cover_retries_are_bounded_and_do_not_count_as_confirmation() {
        let mut state = json!({"phase":"apply"});
        for delay in COVER_DELAYS_MS {
            state["signal"] = json!("option_wait");
            state = step(&state).unwrap();
            assert_eq!(state["phase"], "apply");
            assert_eq!(state["delay"], delay);
            assert!(state.get("haptic").is_none());
        }
        state["signal"] = json!("option_wait");
        assert_eq!(step(&state), Err("option_blocked"));
        state["signal"] = json!("option_touch");
        let mut check = step(&state).unwrap();
        assert_eq!(check["attempt"], 1);
        for signal in ["confirmed", "option_click", "confirmed", "confirmed"] {
            assert_eq!(check["phase"], "check");
            check["signal"] = json!(signal);
            check = step(&check).unwrap();
        }
        assert_eq!(check["phase"], "commit");
        assert!(step(&json!({"phase":"check","signal":"option_wait","attempt":1})).is_err());
    }
    #[test]
    fn multiple_rows_need_one_final_confirmation() {
        let mut s = step(&json!({"phase":"apply","signal":"option_touch"})).unwrap();
        for n in 1..=99 {
            for signal in ["wait", "option_next"] {
                s["signal"] = json!(signal);
                s = step(&s).unwrap();
                assert_eq!(s["phase"], "check");
                assert_eq!(s["stable"], false);
            }
            assert_eq!(s["advanced"], n);
            assert_eq!(s["attempt"], 1);
        }
        s["signal"] = json!("option_next");
        assert_eq!(step(&s), Err("unconfirmed"));
        for phase in ["check", "commit"] {
            s["signal"] = json!("confirmed");
            s["haptic"] = json!(true);
            s = step(&s).unwrap();
            assert_eq!(s["phase"], phase);
        }
        assert_eq!(s["haptic"], true);
    }
    #[test]
    fn no_early_confirmation_or_unbounded_loop() {
        let mut event = step(&json!({"phase":"apply","signal":"sent"})).unwrap();
        for signal in ["confirmed", "wait", "confirmed", "confirmed"] {
            assert_eq!(event["phase"], "check");
            event["signal"] = json!(signal);
            event["haptic"] = json!(true);
            event = step(&event).unwrap();
        }
        assert_eq!(event["phase"], "commit");
        assert_eq!(event["confirmed"], true);
        assert_eq!(event["haptic"], true);
        assert!(step(&event).is_err());
        let mut event = step(&json!({"phase":"apply","signal":"sent"})).unwrap();
        for _ in 1..NORMAL_CHECKS {
            event["signal"] = json!("wait");
            event = step(&event).unwrap();
        }
        event["signal"] = json!("confirmed");
        let done = step(&event).unwrap();
        assert_eq!(done["phase"], "commit");
        assert_eq!(done["confirmed"], false);
        assert_eq!(done["next"], false);
        assert_eq!(done["haptic"], false);
        assert!(step(&done).is_err());
    }
    #[test]
    fn late_multi_readback_reports_whether_the_selection_settled() {
        let mut event = step(&json!({"phase":"apply","signal":"option_touch"})).unwrap();
        let mut elapsed = 0;
        for signal in ["wait"; 7].into_iter().chain(["option_click"]) {
            assert_eq!(event["phase"], "check");
            elapsed += event["delay"].as_u64().unwrap();
            event["multiple"] = json!(true);
            event["signal"] = json!(signal);
            event = step(&event).unwrap();
        }
        assert_eq!(elapsed, 3295);
        let commit_after = |signals: &[&str]| {
            let mut state = event.clone();
            let mut after = 0;
            for signal in signals {
                after += state["delay"].as_u64().unwrap();
                state["multiple"] = json!(true);
                state["signal"] = json!(signal);
                state["next"] = json!(true);
                state["haptic"] = json!(true);
                state = step(&state)?;
                if state["phase"] == "commit" {
                    assert_eq!(state["next"], true);
                    assert_eq!(state["haptic"], true);
                    return Ok((after, state["confirmed"] == true));
                }
            }
            Err("incomplete")
        };
        assert_eq!(commit_after(&["confirmed", "confirmed"]), Ok((1000, true)));
        assert_eq!(
            commit_after(&["wait", "confirmed", "confirmed"]),
            Ok((1650, true))
        );
        assert_eq!(
            commit_after(&["confirmed", "wait", "confirmed"]),
            Ok((1650, false))
        );
        assert_eq!(commit_after(&["wait"; 3]), Ok((1650, false)));
    }
    #[test]
    fn aborts_and_starts() {
        for phase in ["apply", "check", "start"] {
            for code in ["paper", "stale", "same", "covered", "filldraft"] {
                assert_eq!(
                    step(&json!({"phase":phase,"signal":code})).unwrap_err(),
                    code
                );
            }
        }
        assert_eq!(
            step(&json!({"phase":"start","signal":"ready"})).unwrap(),
            json!({"ok":true,"phase":"resolve"})
        );
    }
}
