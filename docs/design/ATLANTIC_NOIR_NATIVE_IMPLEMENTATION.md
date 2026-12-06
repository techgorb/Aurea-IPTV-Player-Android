# AUREA — Atlantic Noir native UI implementation

**Reference source:** `AUREA_UI_UX_Audit.md` and `aurea_iptv_ui_reviewed.html`  
**Reference date:** 27 November 2026  
**Native implementation:** R4.10, app versionName `0.10.80`, versionCode `171`

## Design tokens

| Token | Value | Use |
|---|---|---|
| App background | `#080D19` | Phone and TV screen canvas |
| Primary panel | `#10192B` | Cards, dialogs, settings groups |
| Secondary panel | `#15223A` | Inputs and raised controls |
| Elevated panel | `#1C2D49` | Popups and stronger surfaces |
| Divider / border | `#2B3D5C` | Card and control outlines |
| Primary text | `#F5F7FC` | Titles and primary labels |
| Secondary text | `#9EACC3` | Descriptions and metadata |
| Ocean / action blue | `#168DB9` | Secondary primary-action gradient stop |
| Cool aqua | `#59C9D1` | Primary actions, focus, selection and navigation |
| Status cyan | `#42D5CE` | Progress and selected-state indicators |
| Success | `#69D9A8` | Positive state accents |
| Danger | `#EF4444` | Destructive actions and error status |

Purple, pink/magenta and warm brown are intentionally removed from the shared theme and focus surfaces. Artwork can retain its own original colours.

## Native implementation map

- `MobileUi.kt`: canonical phone palette, text, cards, buttons, fields and primary action gradient.
- `MobileNavigation.kt`: five-tab navigation, selected destination and compact player surface.
- `MobileChoiceDialog.kt`, `MobileDropdown.kt`, `PlayerActionSheet.kt`: consistent navy surfaces, aqua selection and borders.
- `TvUi.kt` and `AureaStyle.kt`: TV palette, D-pad focus, selected rows, source tabs and dialogs; preserve remote focus behaviour.
- `styles.xml`, `colors.xml` and `drawable/*`: system controls, dialog theme, TV focus/source selectors and status/navigation bars.
- Existing mobile home, Live TV, library, series, downloads, settings, source setup and playback screens inherit the shared design tokens. The established portrait/landscape Live TV arrangement remains intact.

## Behaviour preserved

This is a visual-system update, not a replacement of app workflows. Source providers, local catalogue/database, favourites, EPG, downloads and WorkManager ownership, player controls, subtitles, background playback, Android Auto and auto-next logic are unchanged. No HTML prototype is loaded into the application. The prototype, QA JSON and screenshots are retained under `docs/design/` for reference only.

## QA boundary

The supplied prototype audit reports 27 rendered screens and 108 passing browser interaction assertions. Those are prototype QA results only. They do not establish native Android behaviour. The native app still requires a clean Windows Gradle build, Android Lint and APK assembly plus device-level screenshots and interaction checks on phone and TV/remote hardware.
