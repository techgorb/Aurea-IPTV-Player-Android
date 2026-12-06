# AUREA IPTV Player 0.12.4

Install it over 0.12.3. There's no need to clear data.

## TMDB rows and recommendations now work for every source type
- **Xtream and M3U:** checked against the catalogue saved on the phone, as before. Matching is now more tolerant of punctuation, so "Spider-Man: No Way Home" also finds "Spider Man - No Way Home".
- **Stalker:** the full catalogue isn't stored on the phone, so AUREA asks the portal's own search for just the titles it needs:
  - About 90 searches at most per rebuild of the Home rows, 60 for "Because you watched", and 12 for "More like this". They run one at a time with short pauses.
  - Only on Wi-Fi, and never while something is playing.
  - Titles found are saved, so they're never searched again. Titles the portal doesn't have are skipped for 3 days.
  - Can be switched off: Settings → Library & artwork → "Use portal search for Stalker".
- **Rows update after a source refresh.** Home rows are now rebuilt after a source refresh too, so new arrivals appear sooner. The old rows stay on screen while the new ones are built.

## Smart search
Type the kind of thing you want into the Home search:
- "shah rukh khan latest movies", "best tom hanks movies", "christopher nolan movies"
- "hits of 2000 hollywood", "90s bollywood comedy", "top rated sci-fi movies 2010s"
- "new horror series", "best korean drama series", "latest tamil movies"

AUREA works out the actor or director, years or decade, industry or language (Hollywood, Bollywood, Tollywood, Kollywood, Korean…), genre and order (latest, hits, best, popular). It asks TMDB, then shows a **"Smart results"** row with only the titles your sources have. Normal search results still appear below it. It also copes with small spelling slips in actor names, e.g. "shhrukh khan".

## Watch later
- Add movies and series to **Watch later** with:
  - the "Watch later" button on a movie's details screen;
  - "+ Watch later" on a series screen;
  - a long-press on any poster.
- It's a separate list from Favourites, with its own **Watch later** row on Home, right after Continue watching.
- Movies leave the list by themselves once you've finished them.
- Each profile has its own list, and it's included in backups along with watched marks and per-series audio/subtitle choices.
