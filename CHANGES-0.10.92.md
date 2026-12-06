# AUREA IPTV Player 0.10.92
Includes everything in 0.10.91.

## Less text
- Rewrote about 80 on-screen messages, hints and dialogs to be short and plain. Affected screens: Downloads, Settings, Live TV, Library, Search, Backup, Security, Data usage, Add source, Player and Details.
- Removed explainer paragraphs:
  - "OFFLINE VIEWING" label and long empty-state text in Downloads;
  - the Series "offline downloads support…" note, which was also out of date;
  - the Add-source intro and the M3U instructions block.
- Removed the leftover download debug-log code from Downloads.

## Small UX fixes
- In Downloads › Needs attention, tap a title to remove its broken entry. Before, these items had no action.

## Provider compatibility
- Xtream panels that allow only HLS (`allowed_output_formats` without `ts`) now play Live as `.m3u8` instead of failing on `.ts`.
