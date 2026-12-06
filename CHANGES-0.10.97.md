# AUREA IPTV Player 0.10.97 (urgent fix)

## Adding a source failed for every type
- **Cause:** deleting a source left its rows behind in the search index. Those leftover rows could never be cleaned up, because the delete compared a number against text and so matched nothing. The next source to be added reused the same internal row numbers, and saving its catalogue failed with `SQLiteConstraintException (code 19)`, as shown in your App log.
- **Fix:**
  - Search-index rows are now removed by their row number when a source is deleted, refreshed or cleared.
  - Leftover rows from older versions are cleaned up automatically the next time a source is saved or refreshed.
  - You don't need to clear app data or reinstall.
- The first attempt in your log ("No valid Stalker handshake found") was a separate connection error. The second attempt got past it and then hit the issue above.
