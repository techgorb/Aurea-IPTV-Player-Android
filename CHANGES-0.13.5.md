# Aurea IPTV Player 0.13.5

## Renamed
- The app is now called **Aurea IPTV Player** (home screen, playback notification, lock screen).

## Smart search: more accurate results
- **Actor searches** ("shahrukh khan movies") list only films the actor really stars in:
  cameos, guest and special appearances, playing themselves (award shows, documentaries),
  dubbed voice roles (e.g. a Hindi dub of an English film) and bit parts are left out.
- **Same title, different film**: when your source gives a movie's cast and year, a result must
  match them. "Dilwale" (2015) no longer picks up "Dilwale" (1994). Sources without these
  details (many M3U playlists) are matched by title and year as before.
- **Genre searches** ("hindi comedy movies") put real comedies first. Romantic dramas that
  TMDB also tags as comedy (Dilwale Dulhania Le Jayenge, Kal Ho Naa Ho) are left out, and
  dramas with some comedy come after the pure comedies. Asking for "romantic comedy" or
  "comedy drama" still includes them.

## Smart search: steadier screen
- Results no longer shuffle while more are found: new titles are added at the end.
  Franchise lists ("harry potter in order") stay in part order.
- "Show all" stays open while results keep arriving (it used to collapse with every new find).
- "No matches" is no longer shown while smart search is still looking.
