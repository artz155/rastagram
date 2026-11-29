//! Markdown parsing for the message composer.
//!
//! `grammers_client::parsers::parse_markdown_message` is CommonMark based, so
//! `~~strike~~` is not an entity and `__text__` is *strong*, not italic. The
//! composer toolbar uses the Telegram-style markers, so complete `~~` and `__`
//! pairs are masked with private-use characters, parsed together with the rest
//! of the Markdown, and turned into strike/italic entities after the markers
//! have been removed. Masking keeps the parser's offsets correct even when the
//! marker is nested inside bold, code or a link.

use grammers_client::tl;

/// Telegram's limit for one text message, measured in UTF-16 code units.
pub const MAX_MESSAGE_TEXT_LENGTH: usize = 4096;

const STRIKE_MARKER: &str = "~~";
const STRIKE_MASK: char = '\u{E000}';
const ITALIC_MARKER: &str = "__";
const ITALIC_MASK: char = '\u{E001}';

/// Parses composer Markdown into plain text and Telegram entities.
///
/// Returns an error message when the parsed text exceeds
/// [`MAX_MESSAGE_TEXT_LENGTH`].
pub fn parse(text: &str) -> Result<(String, Vec<tl::enums::MessageEntity>), String> {
    let masked = mask_pairs(text, ITALIC_MARKER, ITALIC_MASK);
    let masked = mask_pairs(&masked, STRIKE_MARKER, STRIKE_MASK);
    let (parsed, entities) = grammers_client::parsers::parse_markdown_message(&masked);
    let (clean, entities) = unmask(&parsed, entities);
    if clean.encode_utf16().count() > MAX_MESSAGE_TEXT_LENGTH {
        return Err(format!(
            "message text is longer than {MAX_MESSAGE_TEXT_LENGTH} characters"
        ));
    }
    Ok((clean, entities))
}

/// Replaces the markers of every complete pair with `mask`.
///
/// An unmatched marker is left alone, so it is shown literally instead of
/// silently disappearing.
fn mask_pairs(text: &str, marker: &str, mask: char) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(start) = rest.find(marker) {
        let after_open = &rest[start + marker.len()..];
        let Some(close) = after_open.find(marker) else {
            break;
        };
        out.push_str(&rest[..start]);
        out.push(mask);
        out.push_str(&after_open[..close]);
        out.push(mask);
        rest = &after_open[close + marker.len()..];
    }
    out.push_str(rest);
    out
}

fn unmask(
    text: &str,
    entities: Vec<tl::enums::MessageEntity>,
) -> (String, Vec<tl::enums::MessageEntity>) {
    let mut masks = Vec::new();
    let mut offset = 0i32;
    for ch in text.chars() {
        if ch == STRIKE_MASK || ch == ITALIC_MASK {
            masks.push((offset, ch));
        }
        offset += ch.len_utf16() as i32;
    }

    let positions: Vec<i32> = masks.iter().map(|(offset, _)| *offset).collect();
    let mut entities: Vec<_> = entities
        .into_iter()
        .map(|entity| remap_entity(entity, &positions))
        .collect();
    push_pair_entities(&mut entities, &masks, ITALIC_MASK, EntityKind::Italic);
    push_pair_entities(&mut entities, &masks, STRIKE_MASK, EntityKind::Strike);

    let clean = text
        .chars()
        .filter(|ch| *ch != STRIKE_MASK && *ch != ITALIC_MASK)
        .collect();
    (clean, entities)
}

enum EntityKind {
    Italic,
    Strike,
}

fn push_pair_entities(
    entities: &mut Vec<tl::enums::MessageEntity>,
    masks: &[(i32, char)],
    mask: char,
    kind: EntityKind,
) {
    let positions: Vec<i32> = masks
        .iter()
        .filter(|(_, current)| *current == mask)
        .map(|(offset, _)| *offset)
        .collect();
    for pair in positions.chunks_exact(2) {
        let start = mapped_offset(pair[0] + 1, masks);
        let end = mapped_offset(pair[1], masks);
        if end <= start {
            continue;
        }
        let entity = match kind {
            EntityKind::Italic => tl::types::MessageEntityItalic {
                offset: start,
                length: end - start,
            }
            .into(),
            EntityKind::Strike => tl::types::MessageEntityStrike {
                offset: start,
                length: end - start,
            }
            .into(),
        };
        entities.push(entity);
    }
}

fn mapped_offset(offset: i32, masks: &[(i32, char)]) -> i32 {
    offset - masks.iter().filter(|(mask, _)| *mask < offset).count() as i32
}

/// Shifts one parser entity after the masked markers are removed.
///
/// `parse_markdown_message` only emits these six variants, so the wildcard is
/// unreachable in practice and kept to avoid dropping future additions.
fn remap_entity(entity: tl::enums::MessageEntity, masks: &[i32]) -> tl::enums::MessageEntity {
    use tl::enums::MessageEntity as Entity;

    let shift = |offset: i32, length: i32| {
        let end = offset + length;
        let start = offset - masks.iter().filter(|mask| **mask < offset).count() as i32;
        let end = end - masks.iter().filter(|mask| **mask < end).count() as i32;
        (start, end - start)
    };

    match entity {
        Entity::Bold(entity) => {
            let (offset, length) = shift(entity.offset, entity.length);
            Entity::Bold(tl::types::MessageEntityBold { offset, length })
        }
        Entity::Italic(entity) => {
            let (offset, length) = shift(entity.offset, entity.length);
            Entity::Italic(tl::types::MessageEntityItalic { offset, length })
        }
        Entity::Code(entity) => {
            let (offset, length) = shift(entity.offset, entity.length);
            Entity::Code(tl::types::MessageEntityCode { offset, length })
        }
        Entity::Pre(entity) => {
            let (offset, length) = shift(entity.offset, entity.length);
            Entity::Pre(tl::types::MessageEntityPre {
                offset,
                length,
                language: entity.language,
            })
        }
        Entity::TextUrl(entity) => {
            let (offset, length) = shift(entity.offset, entity.length);
            Entity::TextUrl(tl::types::MessageEntityTextUrl {
                offset,
                length,
                url: entity.url,
            })
        }
        Entity::MentionName(entity) => {
            let (offset, length) = shift(entity.offset, entity.length);
            Entity::MentionName(tl::types::MessageEntityMentionName {
                offset,
                length,
                user_id: entity.user_id,
            })
        }
        other => other,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tl::enums::MessageEntity as Entity;

    fn entity_at(entities: &[Entity], offset: i32) -> Option<&Entity> {
        entities
            .iter()
            .find(|entity| entity_offset(entity) == offset)
    }

    fn entity_offset(entity: &Entity) -> i32 {
        match entity {
            Entity::Bold(value) => value.offset,
            Entity::Italic(value) => value.offset,
            Entity::Code(value) => value.offset,
            Entity::Pre(value) => value.offset,
            Entity::Strike(value) => value.offset,
            Entity::TextUrl(value) => value.offset,
            Entity::MentionName(value) => value.offset,
            _ => -1,
        }
    }

    fn entity_length(entity: &Entity) -> i32 {
        match entity {
            Entity::Bold(value) => value.length,
            Entity::Italic(value) => value.length,
            Entity::Code(value) => value.length,
            Entity::Pre(value) => value.length,
            Entity::Strike(value) => value.length,
            Entity::TextUrl(value) => value.length,
            Entity::MentionName(value) => value.length,
            _ => 0,
        }
    }

    #[test]
    fn parses_bold_italic_code_and_strike() {
        let (text, entities) = parse("**bold** __italic__ `code` ~~strike~~").unwrap();
        assert_eq!("bold italic code strike", text);
        assert!(matches!(entity_at(&entities, 0), Some(Entity::Bold(_))));
        assert!(matches!(entity_at(&entities, 5), Some(Entity::Italic(_))));
        assert!(matches!(entity_at(&entities, 12), Some(Entity::Code(_))));
        assert!(matches!(entity_at(&entities, 17), Some(Entity::Strike(_))));
        assert_eq!(6, entity_length(entity_at(&entities, 17).unwrap()));
    }

    #[test]
    fn removes_every_marker_from_the_sent_text() {
        let (text, entities) = parse("a **b** c __d__ e ~~f~~ g `h`").unwrap();
        assert_eq!("a b c d e f g h", text);
        assert!(!text.contains('*'));
        assert!(!text.contains('~'));
        assert!(!text.contains('`'));
        assert!(!text.contains('_'));
        assert_eq!(4, entities.len());
    }

    #[test]
    fn keeps_link_text_and_url() {
        let (text, entities) = parse("[site](https://example.com)").unwrap();
        assert_eq!("site", text);
        let Entity::TextUrl(link) = entity_at(&entities, 0).unwrap() else {
            panic!("expected a text link");
        };
        assert_eq!(4, link.length);
        assert_eq!("https://example.com", link.url);
    }

    #[test]
    fn strike_nested_in_bold_keeps_both_offsets() {
        let (text, entities) = parse("~~**both**~~").unwrap();
        assert_eq!("both", text);
        let bold = entity_at(&entities, 0).unwrap();
        let strike = entities
            .iter()
            .find(|entity| matches!(entity, Entity::Strike(_)))
            .unwrap();
        assert_eq!(4, entity_length(bold));
        assert_eq!(0, entity_offset(strike));
        assert_eq!(4, entity_length(strike));
    }

    #[test]
    fn italic_nested_in_bold_keeps_both_offsets() {
        let (text, entities) = parse("**__both__**").unwrap();
        assert_eq!("both", text);
        assert!(matches!(entity_at(&entities, 0), Some(Entity::Bold(_))));
        assert!(entities
            .iter()
            .any(|entity| matches!(entity, Entity::Italic(_)) && entity_offset(entity) == 0));
        assert!(entities
            .iter()
            .any(|entity| matches!(entity, Entity::Italic(_)) && entity_length(entity) == 4));
    }

    #[test]
    fn strike_and_bold_after_it_shift_correctly() {
        let (text, entities) = parse("~~x~~ **bold**").unwrap();
        assert_eq!("x bold", text);
        assert_eq!(0, entity_offset(entity_at(&entities, 0).unwrap()));
        assert!(matches!(entity_at(&entities, 2), Some(Entity::Bold(_))));
    }

    #[test]
    fn unmatched_markers_stay_literal() {
        let (text, entities) = parse("a ~~ b __ c").unwrap();
        assert_eq!("a ~~ b __ c", text);
        assert!(entities.is_empty());
    }

    #[test]
    fn emoji_offsets_are_utf16_units() {
        let (text, entities) = parse("😀 **ok**").unwrap();
        assert_eq!("😀 ok", text);
        let bold = entity_at(&entities, 3).unwrap();
        assert_eq!(2, entity_length(bold));
    }

    #[test]
    fn text_at_the_limit_is_allowed() {
        let source = "a".repeat(MAX_MESSAGE_TEXT_LENGTH);
        let (text, _) = parse(&source).unwrap();
        assert_eq!(MAX_MESSAGE_TEXT_LENGTH, text.len());
    }

    #[test]
    fn text_over_the_limit_is_rejected() {
        let source = "a".repeat(MAX_MESSAGE_TEXT_LENGTH + 1);
        let error = parse(&source).unwrap_err();
        assert!(error.contains("4096"), "{error}");
    }

    #[test]
    fn markers_do_not_count_towards_the_limit() {
        let inner = "a".repeat(MAX_MESSAGE_TEXT_LENGTH);
        let (text, entities) = parse(&format!("**{inner}**")).unwrap();
        assert_eq!(MAX_MESSAGE_TEXT_LENGTH, text.len());
        assert!(matches!(entity_at(&entities, 0), Some(Entity::Bold(_))));
    }
}
