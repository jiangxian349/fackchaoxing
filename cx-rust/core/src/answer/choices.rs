use super::{Answer, Kind, OptionText, Outcome, Page};

pub(super) fn clean(t: &str) -> String {
    t.trim_matches(|c| c <= '\u{20}')
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .to_lowercase()
}
fn unique_index(opts: &[OptionText], matches: impl Fn(&OptionText) -> bool) -> Option<usize> {
    let mut hits = opts.iter();
    let first = hits.position(&matches)?;
    (!hits.any(matches)).then_some(first)
}

fn unique_text(opts: &[OptionText], s: &str) -> Option<usize> {
    let wanted = clean(s);
    unique_index(opts, |o| !o.text.is_empty() && clean(&o.text) == wanted)
}

fn truth(s: &str) -> Option<bool> {
    match clean(s).trim_end_matches(['。', '.', '！', '!']) {
        "true" | "正确" | "对" | "是" | "√" | "✓" | "✔" | "yes" => Some(true),
        "false" | "错误" | "错" | "否" | "×" | "✗" | "✘" | "no" => Some(false),
        _ => None,
    }
}
fn letter(s: &str) -> String {
    s.chars()
        .map(|x| match x {
            'Ａ'..='Ｚ' => char::from_u32(x as u32 - 'Ａ' as u32 + 'A' as u32).unwrap_or(x),
            'ａ'..='ｚ' => char::from_u32(x as u32 - 'ａ' as u32 + 'A' as u32).unwrap_or(x),
            _ => x.to_ascii_uppercase(),
        })
        .collect()
}
impl Page {
    fn key_for(&self, s: &str) -> Option<usize> {
        let wanted = letter(s);
        self.options
            .iter()
            .position(|opt| letter(opt.key.trim()) == wanted)
    }
    fn map_choice(&self, s: &str) -> Outcome<usize> {
        let value = s.trim();
        if let Some(i) = self
            .key_for(value)
            .or_else(|| unique_text(&self.options, value))
        {
            return Ok(i);
        }
        if self.kind == Kind::Judge {
            if let Some(b) = truth(value) {
                if let Some(i) = unique_index(&self.options, |o| {
                    truth(&o.text) == Some(b) || truth(&o.key) == Some(b)
                }) {
                    return Ok(i);
                }
            }
        }
        if let Some((a, b)) = value.split_once(['.', '、', ':', '：']) {
            if let Some(i) = self.key_for(a.trim()) {
                if b.trim().is_empty() || clean(&self.options[i].text) == clean(b) {
                    return Ok(i);
                }
            }
        }
        Err("no_match")
    }
    pub(super) fn decode_choices(&self, parts: Vec<String>) -> Outcome<Answer> {
        let mut picked = vec![false; self.options.len()];
        for part in parts {
            if let Ok(k) = self.map_choice(&part) {
                picked[k] = true;
                continue;
            }
            if self.kind != Kind::Multiple {
                return Err("no_match");
            }
            let split: Vec<_> = part
                .split([',', '，', '、', ';', '；', '|', '#', '/', '\n'])
                .filter(|s| !s.trim().is_empty())
                .collect();
            if split.len() > 1 {
                for one in split {
                    picked[self.map_choice(one)?] = true;
                }
            } else {
                for c in letter(&part).chars().filter(|c| !c.is_whitespace()) {
                    if !c.is_ascii_uppercase() {
                        return Err("no_match");
                    }
                    picked[self.key_for(&c.to_string()).ok_or("no_match")?] = true;
                }
            }
        }
        let indices: Vec<_> = (0..picked.len()).filter(|&i| picked[i]).collect();
        if indices.is_empty() || self.kind != Kind::Multiple && indices.len() != 1 {
            return Err("no_match");
        }
        Ok(Answer {
            kind: self.kind,
            indices,
            values: Vec::new(),
        })
    }
}
