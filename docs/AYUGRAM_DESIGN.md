# AyuGram-inspired design

The reference screens are AyuGram/exteraGram on Android: a black canvas, a red
accent, blocky 7×7 pixel icons, large rounded profile actions and a floating
pill navigation bar. This document separates the visual language from the
Telegram functions behind it so the shell can change with the theme instead of
hardcoding a screenshot.

## Visual language

- **Canvas**: pure black in dark mode (`#000000`), white in light mode. Cards and
  action pills use the neutral surface containers (`#1C1C1E` in dark).
- **Accent**: red preset (`E53935` light / `FF5A52` dark), with the existing
  blue/green/purple/orange/pink/teal presets still available in
  Appearance → Accent colour. New installs default to red.
- **Icons**: `PixelIcon` draws 7×7 blocky glyphs (chats, settings, profile,
  camera, edit, shield, sun, archive, group, saved, plugins, QR, globe, feed,
  phone, at, calendar, music, star). They are used for the bottom navigation and
  profile action pills; existing Material icons remain for dense settings rows.
- **Navigation**: `AyuFloatingBottomBar` is a translucent rounded surface with
  three items. The selected item gets a rounded accent-tinted background and an
  accent icon/label. It remains a normal composable in the layout column, so the
  existing route/back/drawer logic is unchanged.
- **Profile**: no top app bar when Profile is opened from the bottom tab; avatar,
  name, username and phone stay centered. Three equal action pills (photo, edit,
  settings) sit below the header, followed by phone/bio/username info rows. The
  existing rows for story, plugins and logout remain below.

## Functions in the reference and their status

| Reference surface | AyuRust status |
|---|---|
| Change photo | Already implemented via the system photo picker and MTProto avatar upload; now also exposed as a pill. |
| Edit profile | Existing name/bio/username dialog; reused by the pill. |
| Settings | Existing settings catalog, now reachable from the profile pill. |
| Phone, bio, username | Existing `SelfProfile` fields, rendered as compact info rows. |
| Online/“в сети” | No reliable presence source on this client yet; not faked. |
| Profile music card | A local music card and full player are implemented: import audio via SAF, play/pause, previous/next, seek, and playlists. It is explicitly local-only; the Telegram `saved_music` profile field is not synced yet. |
| Publications/Archive/Gifts tabs | Requires gifts/stars/archive-of-publications server APIs and data models; not faked. |
| Drawer accounts, ghost, archive, plugins, QR | Already implemented in the existing drawer; visual icons can be migrated incrementally. |
| Colored settings tiles | Existing `TelegramSettingsRow` tones are retained and inherit the red/dark palette. |
| Theme switching | Existing light/dark toggle + accent dialog; the new tokens make both modes follow the chosen accent. |

## Deliberately not copied

- No private Java classes or Xposed hooks are required; all surfaces are Compose
  or existing MTProto calls.
- The reference’s fake/placeholder gifts, stars and premium counters are not
  shown until the corresponding backend calls exist.
- No hardcoded black-on-light or red-on-dark: every new surface reads
  `MaterialTheme.colorScheme`, so an imported `.attheme` or a light system theme
  still works.

## Verification

JVM/Compose compilation plus the existing screenshot harnesses cover the shared
bottom bar and profile components. Device screenshots for the signed-in profile
remain a manual step while the test emulator has no authorized account.
