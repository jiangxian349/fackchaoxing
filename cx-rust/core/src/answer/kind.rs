use super::{Answer, Kind, Outcome, Page};

pub(super) struct Rule {
    pub instruction: &'static str,
    pub decode: fn(&Page, Vec<String>) -> Outcome<Answer>,
}

impl Kind {
    pub fn instruction(self) -> &'static str {
        self.rule().instruction
    }

    pub(super) fn rule(self) -> Rule {
        match self {
            Self::Single => Rule {
                instruction: "单选，只返回一个选项标号。",
                decode: Page::decode_choices,
            },
            Self::Multiple => Rule {
                instruction: "多选，每个标号作为数组中单独的一项。",
                decode: Page::decode_choices,
            },
            Self::Judge => Rule {
                instruction: "判断，只返回与判断结果相符的选项标号。",
                decode: Page::decode_choices,
            },
            Self::Fill => Rule {
                instruction: "填空，按页面顺序每空一项，数量必须与 blanks 一致。保留数字格式。",
                decode: Page::decode_fields,
            },
            Self::Text => Rule {
                instruction: "简答，返回一项清晰完整的文字。",
                decode: Page::decode_fields,
            },
        }
    }
}
