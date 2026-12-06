import com.techgorb.iptv.nativeapp.provider.ProviderRefreshRetryPolicy

private fun expect(label: String, actual: Boolean, expected: Boolean) {
    check(actual == expected) { "$label: expected=$expected actual=$actual" }
    println("PASS: $label")
}

fun main() {
    expect("Xtream retries when authoritative media URL changes",
        ProviderRefreshRetryPolicy.shouldRetryXtream("https://api.example/movie/u/p/1.mp4", "https://cdn.example/movie/u/p/9.mkv"), true)
    expect("Xtream does not retry unchanged media URL",
        ProviderRefreshRetryPolicy.shouldRetryXtream("https://api.example/movie/u/p/1.mp4", "https://api.example/movie/u/p/1.mp4"), false)
    expect("Xtream does not retry on blank refreshed URL",
        ProviderRefreshRetryPolicy.shouldRetryXtream("https://api.example/movie/u/p/1.mp4", ""), false)
    expect("Xtream does not retry when original URL is blank",
        ProviderRefreshRetryPolicy.shouldRetryXtream("", "https://cdn.example/movie/u/p/9.mkv"), false)
    expect("Stalker retries changed create_link URL",
        ProviderRefreshRetryPolicy.shouldRetryStalker("http://portal/play/1", "http://cdn/play/1?token=2", emptyMap(), emptyMap()), true)
    expect("Stalker retries same link when MAG authorization headers rotate",
        ProviderRefreshRetryPolicy.shouldRetryStalker("http://portal/play/1", "http://portal/play/1", mapOf("Authorization" to "Bearer old"), mapOf("Authorization" to "Bearer new")), true)
    expect("Stalker does not retry unchanged URL and headers",
        ProviderRefreshRetryPolicy.shouldRetryStalker("http://portal/play/1", "http://portal/play/1", mapOf("User-Agent" to "MAG"), mapOf("User-Agent" to "MAG")), false)
    expect("Stalker does not retry blank refreshed link even when headers rotate",
        ProviderRefreshRetryPolicy.shouldRetryStalker("http://portal/play/1", "", mapOf("Authorization" to "old"), mapOf("Authorization" to "new")), false)
}
