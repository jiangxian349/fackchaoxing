//! Stable HTTP facade. Request builders and decoders never open sockets.
mod ai;
mod config;
mod response;
mod routes;
mod transport;

pub use ai::ai_body;
pub(crate) use ai::request_answer;
pub use config::{ApiFormat, Config, Effort};
pub use response::extract;
pub use routes::{ai_route, endpoint, list_models, model_routes};
pub use transport::{Auth, Fetch, Https};

#[cfg(all(test, not(target_os = "android")))]
#[path = "../fixtures/loopback.rs"]
mod loopback;
