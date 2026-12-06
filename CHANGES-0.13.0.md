# AUREA IPTV Player 0.13.0

Install it over 0.12.7. There's no need to clear data.

## Smarter search, for every source type
- **"Movies like X":** "drishyam like movies", "movies like interstellar", "similar to breaking bad series". Uses TMDB's recommended and similar titles.
- **Franchises in order:** "harry potter movie series in sequence", "fast and furious in order", "golmaal movies".
  - Results come in release order, with a number (1, 2, 3…) on each poster and a ✓ on the ones you've watched.
  - A missing number means your sources don't have that part.
- **Studios:** "marvel movies", "pixar", "yrf", "dharma", "ghibli", "netflix series".
- **Topics:** "time travel movies", "zombie series", "heist movies", "true story movies", "christmas movies", "cricket movies".
- **Mood words:** funny, scary, thrilling, emotional and similar words now count as genres.
- **Spelling-tolerant normal search:** "pathan" finds "Pathaan", "dilwale dulhaniya" finds "Dilwale Dulhania". This kicks in when the exact search finds little.
- **🎤 Voice search** on Home uses Android's own speech recognition. No extra permission is needed, and AUREA itself sends nothing.

## AI help with Google Gemini (optional, free key)
- **Setup:** Settings → Library & artwork → **Gemini API key**. Paste only the key from Google AI Studio; the project name and number aren't needed. Tap "Save & test", then "AI search" turns on.
- **AI search:** when smart search doesn't understand the words (three or more), Gemini does. For example "that movie where a man is stuck on Mars" or "hindi thrillers like drishyam but newer". Results appear as **AI picks**, showing only titles your sources have.
- **✨ What should I watch?** (Home, top bar): pick a mood, movie or series, and a language, and get picks from your own library.
- **Fixing messy titles:** when TMDB can't match a provider name (e.g. "TOP|IN 4K Pathaan HDCAM Dual"), Gemini works out the real title, then TMDB is searched again.
- **Saving your free quota:** answers are saved for 7 days, so repeating a search doesn't use any quota. If the free daily quota runs out, AI pauses for an hour and smart search carries on.

### Privacy
- **Sent to Google:** only the words you typed, or one catalogue title when fixing a match.
- **Never sent:** provider addresses, usernames, passwords, MAC addresses, device IDs, watch history, or which provider you use.
- **The key:** stored encrypted on the phone and only ever sent to Google itself. It's never written to the App log, and backups encrypt it like the TMDB key.
- **App log:** AI lines (`AI KEY_OK`, `AI SEARCH_ANSWERED`, `TMDB MATCHED_WITH_AI`) contain counts only, never what you searched.
- **Google's free tier:** Google may use free-tier requests to improve its services. That's why nothing personal is ever sent.
