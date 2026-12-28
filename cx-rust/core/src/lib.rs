//! Shared domain, application services and Android boundary for Study.
// Cargo tracks option_env! in the crate dependency file. A restored source
// timestamp must not make Android or host tests reuse an older library.
const _: Option<&str> = option_env!("CX_STUDY_BUILD_INPUT");

#[cfg(target_os = "android")]
mod android;
pub mod answer;
pub mod client;
pub mod engine;
mod session;
#[cfg(target_os = "android")]
mod web;
