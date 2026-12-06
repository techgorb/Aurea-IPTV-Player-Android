# AUREA IPTV Player 0.12.7

Install it over 0.12.6. There's no need to clear data.

## Better matching of TMDB titles to your sources (all source types)
- **Spelling variants now match**, which is very common with Hindi and other Indian titles:
  - "Zamaana Deewana" = "Zamana Diwana", "Chaahat" = "Chahat", "Kuch Kuch Hota Hai" = "Kuchh Kuchh Hota Hai", "Kabhi Haan Kabhi Naa" = "Kabhi Haan Kabhi Na".
  - Short titles also need the same release year, so "Darr" isn't mistaken for "Door".
  - Applies everywhere TMDB titles are looked up: smart search, actor pages, "More like this", Home rows and recommendations.
- **Xtream and M3U:** checked against the catalogue saved on the phone.
- **Stalker:** if the portal search finds nothing with TMDB's spelling, AUREA tries once more with a simpler spelling ("Chahat" for "Chaahat"), because portal search only matches the exact letters. Titles found are saved as before.
- Smart search now shows up to 40 matches (was 20) and may use a few more portal searches on Stalker. Actor pages likewise.

## Search results as a poster grid
- Home search now shows results as a grid of posters instead of long sideways rows, the way Netflix and Prime search looks.
- This applies to Smart results, Movies, Series and Channels.
- The first rows show straight away; tap "Show all" for the rest.
