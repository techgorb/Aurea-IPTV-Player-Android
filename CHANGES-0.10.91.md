# AUREA IPTV Player 0.10.91

## Downloads: resuming fixed for all sources
- **Xtream:** the provider's CDN gives no file fingerprint (ETag), so after an error the app used to fall back to a cache that started again from 0 %. It now always resumes the same partial file. Each resume checks a 64 KB overlap so a different file is never stitched onto the saved part.
- **Network changes (mobile data ↔ Wi-Fi):** a dropped connection no longer ends the download. The app clears the dead connections, waits up to 3 minutes for a working network (unmetered only when Wi-Fi-only is on), then continues from the saved bytes. It can reconnect up to 40 times in one run.
- **Background retries:** raised from 4 to 25 attempts, with increasing waits between them.
- **Expired links (Stalker and Xtream redirects):** an HTTP 401, 403, 404 or 410 in the middle of a download now fetches a fresh link and keeps the saved progress.
- **File check before downloading:** the app now asks for only the first 128 KB to read the file size, instead of starting a full download. This avoids clashing with providers that allow only one connection.
- **Notifications:** a "Download failed" notification now appears only after all retries have run out.

## One app log
- Replaced the separate download problem log, the playback diagnostics and the TV "VOD catalogue diagnostic" with one log: **Settings › App log**.
- **What it records:**
  - sources added, edited or deleted;
  - catalogue refresh started, finished or failed;
  - connection tests;
  - stream links prepared;
  - which player started (VLC or Media3), fallbacks and playback errors;
  - downloads queued, paused, resumed, reconnecting, link refreshed, completed or failed.
- **Buttons:** Share (also copies the log) and Clear. The log keeps about the last 2,500 lines.
- **Privacy:** before anything is written, the log removes:
  - every saved username, password and MAC address;
  - tokens, cookies, serial numbers and device IDs;
  - e-mail addresses;
  - full URLs (only the server name is kept).
- Old log files are deleted on first launch.
