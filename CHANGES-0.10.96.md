# AUREA IPTV Player 0.10.96
Includes everything in 0.10.91–0.10.95.

## Search on the provider side, checked against your TiviMate captures
- **Stalker:** searches the portal itself, as TiviMate does (`get_ordered_list&category=0&search=…`), so titles you haven't loaded can still be found.
  - **New:** portals with a separate Series section are searched there too, at the same time. Before, only the Movies (vod) section was searched, so series could be missed.
  - Applies to Home search and to the Movies and Series search boxes.
  - Removed the "Still indexing" message, since the app no longer bulk-indexes Stalker.
- **Xtream:** there is no real search request in Xtream; TiviMate searches its own downloaded copy of the full lists.
  - Once the full lists have loaded, search uses that complete local copy instantly and asks the provider nothing.
  - While a source isn't fully loaded yet (first import still running, or it failed), search now checks the provider's whole list. Before, it stopped after the first 3,000 entries.
- **Live TV:** channel lists are always loaded in full (as in TiviMate), so local search covers every channel.
- Each provider search is recorded in Settings › App log.
