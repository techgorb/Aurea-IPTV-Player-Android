import com.techgorb.iptv.nativeapp.data.MacAddress

fun main() {
    val expected = "00:1A:79:12:34:56"
    val accepted = listOf(
        expected,
        "00:1a:79:12:34:56",
        "00-1a-79-12-34-56",
        "00:1a-79:12-34:56",
        "001A79123456",
        "001a.7912.3456",
        "  00:1a:79:12:34:56  ",
        "00:1a:79:12:34:56\u200B",
        "００：１ａ：７９：１２：３４：５６",
        "00:1a:79:\u00a012:34:56"
    )
    accepted.forEach { sample -> check(MacAddress.normalize(sample) == expected) { "Incorrectly rejected: $sample" } }
    val rejected = listOf(
        "", "00:1A:79", "00:1A:79:12:34:5G", "00:1A:79:12:34:567",
        "00:1A:79:12:34:56:78", "GGGGGGGGGGGG", "http://example.test",
        "00:1A:79:12:34:56;malicious", "00:1A:79:12:34:5"
    )
    rejected.forEach { sample -> check(MacAddress.normalize(sample) == null) { "Incorrectly accepted: $sample" } }
    println("PASS: MAC normalization ${accepted.size} accepted / ${rejected.size} rejected")
}
