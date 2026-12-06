import com.techgorb.iptv.nativeapp.ui.SeasonDisplayNames
fun main() {
    val cases=listOf(
        Triple("Dexter","Dexter Season 1",1) to "Season 1",
        Triple("Dexter","Dexter - Season 2",2) to "Season 2",
        Triple("Dexter","S03",3) to "Season 3",
        Triple("Dexter","Season 4",4) to "Season 4",
        Triple("Dexter","All episodes",0) to "All episodes",
        Triple("Dexter","",5) to "Season 5"
    )
    for ((args,expected) in cases) {
        val actual=SeasonDisplayNames.format(args.first,args.second,args.third)
        check(actual==expected) {"${args.second}: $actual expected $expected"}
    }
    println("PASS: show title is not repeated in season labels")
}
