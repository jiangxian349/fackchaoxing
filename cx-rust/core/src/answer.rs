mod choices;
mod kind;
mod tokens;
use choices::clean;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeSet;

pub(crate) const MAX_OPTIONS: usize = 100;

pub type Outcome<T> = std::result::Result<T, &'static str>;

#[derive(Clone, Copy, PartialEq, Eq, Debug, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Kind {
    Single,
    Multiple,
    Judge,
    Fill,
    Text,
}
#[derive(Clone, Debug, Deserialize, Serialize, PartialEq, Eq)]
pub struct OptionText {
    pub key: String,
    pub text: String,
}
#[derive(Clone, Deserialize, Serialize, Debug)]
pub struct Picture {
    pub data: String,
    #[serde(default)]
    pub option: String,
}
#[derive(Clone, Deserialize, Serialize, Debug)]
pub struct Page {
    pub title: String,
    pub kind: Kind,
    #[serde(default)]
    pub options: Vec<OptionText>,
    #[serde(default)]
    pub blanks: usize,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub images: Vec<Picture>,
}
#[derive(Clone, Serialize, Debug, PartialEq, Eq)]
pub struct Answer {
    pub kind: Kind,
    pub indices: Vec<usize>,
    pub values: Vec<String>,
}

impl Page {
    pub fn validate(&mut self) -> Outcome<()> {
        // Preserve indentation and newlines inside the prompt.
        self.title = self.title.trim().to_owned();
        if self.title.is_empty() || self.title.len() > 24000 || self.title.contains('\0') {
            return Err("question");
        }
        if self.options.len() > MAX_OPTIONS {
            return Err("options");
        }
        let mut keys = BTreeSet::new();
        for o in &self.options {
            if o.text.len() > 4096
                || o.key.is_empty()
                || o.key.len() > 24
                || !keys.insert(clean(&o.key))
            {
                return Err("options");
            }
        }
        match self.kind {
            Kind::Fill if self.blanks == 0 => return Err("blank_count"),
            Kind::Text | Kind::Fill => {}
            _ if self.options.len() < 2 => return Err("options"),
            _ => {}
        }
        self.check_images()
    }
    pub(crate) fn check_images(&self) -> Outcome<()> {
        if self.images.len() > 4
            || self
                .images
                .iter()
                .map(|image| image.data.len())
                .sum::<usize>()
                > 290_000
            || self.images.iter().any(|image| {
                !image.option.is_empty() && !self.options.iter().any(|row| row.key == image.option)
            })
        {
            return Err("image");
        }
        Ok(())
    }
    pub fn decode(&self, v: &Value) -> Outcome<Answer> {
        let parts = tokens::tokens(v, self.kind, self.blanks)?;
        (self.kind.rule().decode)(self, parts)
    }

    fn decode_fields(&self, parts: Vec<String>) -> Outcome<Answer> {
        let required = if self.kind == Kind::Text {
            1
        } else {
            self.blanks
        };
        if parts.len() != required || parts.iter().any(|t| t.trim().is_empty()) {
            return Err("blank_count");
        }
        Ok(Answer {
            kind: self.kind,
            indices: Vec::new(),
            values: parts,
        })
    }
}
