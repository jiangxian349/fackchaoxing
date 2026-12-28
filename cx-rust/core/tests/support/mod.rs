//! The same no-network transport serves engine, route and fallback tests.
use cxstudy::answer::Outcome;
use cxstudy::client::{Auth, Fetch};
use serde_json::Value;
use std::cell::RefCell;
use std::time::Duration;
use url::Url;

pub struct Request {
    pub url: Url,
    pub headers: Vec<(&'static str, String)>,
    pub body: Option<Value>,
}

#[derive(Default)]
pub struct Wire {
    pub calls: RefCell<Vec<Request>>,
    pub replies: RefCell<Vec<Outcome<Value>>>,
    pub fallback: Option<Outcome<Value>>,
}
impl Fetch for Wire {
    fn fetch(
        &self,
        url: Url,
        auth: Auth<'_>,
        body: Option<Value>,
        limit: Duration,
    ) -> Outcome<Value> {
        assert!(limit > Duration::ZERO && limit <= Duration::from_secs(90));
        self.calls.borrow_mut().push(Request {
            url,
            headers: auth.headers(),
            body,
        });
        let mut pending = self.replies.borrow_mut();
        if pending.is_empty() {
            self.fallback.clone().expect("unexpected HTTP request")
        } else {
            pending.remove(0)
        }
    }
}
