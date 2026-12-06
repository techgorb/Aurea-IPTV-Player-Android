# AUREA IPTV Player 0.12.3

Install it over 0.12.2. There's no need to clear data.

## Series screen
- **Fixed: seasons and episodes disappeared** in both orientations. Once TMDB started working, its details box grew so tall that the episode list was squeezed down to nothing. Now:
  - **Portrait:** a short TMDB summary (title, rating, three lines of plot). "More · cast, trailer, similar titles" opens the full details.
  - **Landscape:** details on the left (scrollable), and seasons and episodes on the right.
- **Series backdrop:** the series now shows a wide picture at the top, from TMDB or else from your provider.

## TMDB details (movies and series)
- **Matched title and year shown at the top**, e.g. "Oppenheimer (2023)", so you can confirm TMDB found the right one. If not, use "Wrong or missing? Fix match".
- **Cast with photos**, Netflix/Prime style: a sideways row of round photos with each actor's name and character. The photos are small and only load when shown, so the effect on speed and data is minor.
- **"More like this · in your library" is now a row of posters** instead of a text list. It only shows titles your sources actually have, with better title and year matching so remakes aren't mixed up.
- **Trailers play inside the app** in full screen, using YouTube's own embedded player. "Open in YouTube" is still there for the few videos whose owners don't allow playback in other apps.
- Movie details now use TMDB's wide backdrop at the top when available.

## Home
- **Recommendations from what you've watched:**
  - "Because you watched …" rows for your two most recent titles.
  - A "Top picks for you" row mixing suggestions from up to eight recent titles.
  - Only titles your sources have, and never anything you've already watched.
  - Separate for each profile.
- **New TMDB rows, limited to what your sources have:** Trending movies this week, Trending series this week, New releases, New series, Top rated movies, Top rated series.
- These rows are built in the background the first time and saved for 12 hours, so Home opens instantly afterwards. A row only appears if your sources have at least 3 of its titles.
