# AUREA IPTV Player 0.13.3

Install it over 0.13.2. There's no need to clear data.

## Smart search results not appearing
- **Cause:** smart search found the titles (your log showed 35 Akshay Kumar films on the phone plus 5 on Stalker), but the row could be thrown away before it was shown. The app checked an internal "current search" value that other screen updates can reset.
- It now checks what's actually typed in the search box. If the box still holds those words, the row is shown.
- **While smart search works**, a line appears under the search box: "✨ Smart search · finding matching titles in your sources…". This makes it clear it's still working; checking many titles on Stalker can take several seconds.
- **New App log lines:**
  - `SEARCH SMART_ROW_SHOWN results=N`: the row appeared, with N titles.
  - `SEARCH SMART_ROW_SKIPPED reason=search_changed`: you changed the search before it finished.
  - `SEARCH SMART_NOT_UNDERSTOOD`: the words weren't recognised as a smart search (and AI search was off or unavailable).

## Recent searches
- The recent-search chips under the search box no longer disappear after your first search.
