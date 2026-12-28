use super::ai_route;
use crate::answer::Outcome;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ApiFormat {
    #[default]
    #[serde(alias = "")]
    Auto,
    Openai,
    Anthropic,
    Responses,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Effort {
    #[default]
    #[serde(alias = "")]
    Auto,
    Off,
    Minimal,
    Low,
    Medium,
    High,
    Xhigh,
    Max,
}

impl Effort {
    pub(super) fn budget(self) -> u32 {
        match self {
            Self::Auto | Self::Off => 0,
            Self::Minimal => 1024,
            Self::Low => 2048,
            Self::Medium => 4096,
            Self::High => 8192,
            Self::Xhigh => 12288,
            Self::Max => 16384,
        }
    }
    pub(super) fn parameter(self) -> Value {
        if self == Self::Off {
            json!("none")
        } else {
            json!(self)
        }
    }
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields, rename_all = "camelCase")]
pub struct Config {
    pub enabled: bool,
    pub haptic: bool,
    pub auto_next: bool,
    pub ai: bool,
    pub vision: bool,
    pub model: String,
    pub endpoint: String,
    pub api_format: ApiFormat,
    pub api_full_url: bool,
    pub thinking_effort: Effort,
    pub api_key: String,
    pub instruction: String,
    pub timeout: u64,
    pub diagnostics: bool,
}
impl Default for Config {
    fn default() -> Self {
        Self {
            enabled: true,
            haptic: true,
            auto_next: false,
            ai: false,
            vision: false,
            model: String::new(),
            endpoint: String::new(),
            api_format: ApiFormat::Auto,
            api_full_url: false,
            thinking_effort: Effort::Auto,
            api_key: String::new(),
            instruction: String::new(),
            timeout: 30,
            diagnostics: false,
        }
    }
}
fn credential(key: &str) -> Outcome<()> {
    if key.len() > 4096 || !key.bytes().all(|c| (33..=126).contains(&c)) {
        return Err("key_format");
    }
    Ok(())
}
impl Config {
    pub fn checked(mut self) -> Outcome<Self> {
        self.api_key = self.api_key.trim().to_owned();
        self.endpoint = self.endpoint.trim().to_owned();
        self.model = self.model.trim().to_owned();
        credential(&self.api_key)?;
        if self.ai && (self.model.is_empty() || self.endpoint.is_empty()) {
            return Err("ai_config");
        }
        if !self.endpoint.is_empty() {
            ai_route(&self)?;
        }
        if self.instruction.len() > 6000
            || self.model.len() > 192
            || self.model.chars().any(char::is_control)
        {
            return Err("length");
        }
        if !(5..=90).contains(&self.timeout) {
            return Err("timeout_config");
        }
        Ok(self)
    }
    pub fn public(&self) -> Value {
        json!({"ok":true,"enabled":self.enabled && self.ai,
            "vision":self.ai && self.vision,"diagnostics":self.diagnostics})
    }
}
