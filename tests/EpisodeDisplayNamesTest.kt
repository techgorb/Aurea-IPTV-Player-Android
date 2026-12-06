import com.techgorb.iptv.nativeapp.ui.EpisodeDisplayNames
fun main() {
    val cases=mapOf(
        "Dexter. Episode 1" to "Episode 1",
        "Dexter - Episode2" to "Episode 2",
        "Dexter: Season 1 · Episode 3" to "Episode 3",
        "Dexter S02E04" to "Episode 4",
        "Season 2 · Episode 5" to "Episode 5",
        "Dexterity Episode 3" to "Dexterity Episode 3",
        "Pilot" to "Pilot"
    )
    for((input,expected) in cases) {
        val actual=EpisodeDisplayNames.format("Dexter",input)
        check(actual==expected) {"$input -> $actual expected $expected"}
    }
    check(EpisodeDisplayNames.format("Dexter","Dexter","Season 1 · Episode 6")=="Episode 6")
    println("PASS: episode labels remove repeated series and season prefixes")
}
