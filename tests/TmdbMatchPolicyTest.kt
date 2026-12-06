import com.techgorb.iptv.nativeapp.data.TmdbMatchPolicy

fun main() {
    val noisy = TmdbMatchPolicy.titleQueries("A+ - A Beautiful Mind (2001) [1080p]")
    check(noisy.any { it.equals("a beautiful mind", true) }) {
        "Dynamic title candidates did not isolate the title after an arbitrary prefix/suffix: $noisy"
    }
    val wrapped = TmdbMatchPolicy.titleQueries("Provider Collection - Some Long Film Title - Multi Audio 1080p")
    check(wrapped.any { it.equals("some long film title", true) }) {
        "Title candidates did not retain a middle title between provider labels: $wrapped"
    }
    val embeddedProviderNoise = TmdbMatchPolicy.titleQueries(
        "Provider Collection Hindi Dubbed Prime Exclusive The Great Indian Kitchen WEB-DL HDR 10bit"
    )
    check(embeddedProviderNoise.take(8).any { it.equals("the great indian kitchen", true) }) {
        "The likely title must be included in the first TMDB search tranche when it is surrounded by a prefix and suffix: $embeddedProviderNoise"
    }
    val bothTitles = TmdbMatchPolicy.titleQueries(
        "Provider Mega Collection Hindi Dubbed 2160p 2024 Special Edition Extended Release",
        "Original International Film Title"
    )
    check(bothTitles.any { it.equals("original international film title", true) }) {
        "The original title was crowded out by provider-title variants: $bothTitles"
    }

    val exactTitle = TmdbMatchPolicy.Candidate(
        title = "The Example Film", releaseDate = "2020-08-01",
        overview = "A family discovers a hidden map and travels across the country.",
        cast = emptyList(), directors = emptyList(), genres = emptyList(), tmdbId = 100L
    )
    val noCastHint = TmdbMatchPolicy.score(
        TmdbMatchPolicy.Hints(
            title = "The Example Film", year = "2020",
            overview = "A family discovers a hidden map and travels across the country."
        ), exactTitle
    )
    val withUnavailableCast = TmdbMatchPolicy.score(
        TmdbMatchPolicy.Hints(
            title = "The Example Film", year = "2020",
            overview = "A family discovers a hidden map and travels across the country.",
            cast = listOf("Unknown Provider Actor")
        ), exactTitle
    )
    check(kotlin.math.abs(noCastHint.confidence - withUnavailableCast.confidence) < 0.0001) {
        "Missing TMDB cast data should be neutral, not treated as a mismatch"
    }

    val wrongDescription = TmdbMatchPolicy.score(
        TmdbMatchPolicy.Hints(
            title = "The Example Film", year = "2020",
            overview = "A detective investigates a space station after a mysterious signal.",
            cast = listOf("Actor One", "Actor Two")
        ),
        exactTitle.copy(cast = listOf("Actor One", "Actor Two"))
    )
    check(wrongDescription.confidence < noCastHint.confidence) {
        "Conflicting synopsis evidence must reduce the match confidence"
    }

    val exactId = TmdbMatchPolicy.score(
        TmdbMatchPolicy.Hints(
            title = "The Example Film", year = "2020",
            overview = "A family discovers a hidden map and travels across the country.", tmdbId = 100L
        ), exactTitle
    )
    check(exactId.confidence >= noCastHint.confidence && "provider TMDB ID" in exactId.matchedSignals)
    val staleIdWithWrongTitle = TmdbMatchPolicy.score(
        TmdbMatchPolicy.Hints(title = "Completely different provider title", tmdbId = 100L), exactTitle
    )
    check(staleIdWithWrongTitle.confidence == 0.0 && staleIdWithWrongTitle.matchedSignals.isEmpty()) {
        "A stale provider TMDB ID must not override a contradictory VOD title"
    }
    val orderedCast = TmdbMatchPolicy.score(
        TmdbMatchPolicy.Hints(title = "The Example Film", cast = listOf("Downey Jr, Robert", "Actor Two")),
        exactTitle.copy(cast = listOf("Robert Downey Jr.", "Actor Two", "Actor Three", "Actor Four"))
    )
    check("cast" in orderedCast.matchedSignals) { "Cast matching should tolerate reordered names and partial provider casts" }
    val languageAlias = TmdbMatchPolicy.score(
        TmdbMatchPolicy.Hints(title = "The Example Film", language = "English"),
        exactTitle.copy(language = "en")
    )
    check("language" in languageAlias.matchedSignals) { "Language name/code aliases should match" }
    val actualTitle = TmdbMatchPolicy.titleQueries("Hindi Medium")
    check(actualTitle.any { it.equals("hindi medium", true) }) { "A real title containing a language word must not be stripped" }
    println("PASS: dynamic embedded-title windows, neutral missing metadata, synopsis conflict, ID cross-validation, partial/reordered cast and language aliases")
}
