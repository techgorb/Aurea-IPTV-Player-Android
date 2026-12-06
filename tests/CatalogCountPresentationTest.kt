import com.techgorb.iptv.nativeapp.data.*

fun main() {
    check(CatalogCountPolicy.dominantSampleKind(9,5)==Kind.MOVIE)
    check(CatalogCountPolicy.dominantSampleKind(5,9)==Kind.SERIES)
    check(CatalogCountPolicy.dominantSampleKind(7,7)==null)
    check(CatalogCountPolicy.dominantSampleKind(0,0)==null)
    val unknown=CatalogCountPresentation.ProviderCounts(vod=101_400,series=null)
    val movie=CatalogCountPresentation.forKind(SourceType.STALKER,Kind.MOVIE,1_208,unknown,95_695L to 26_324L)
    val series=CatalogCountPresentation.forKind(SourceType.STALKER,Kind.SERIES,831,unknown,95_695L to 26_324L)
    check(movie.value.startsWith("~")) {movie}
    check(series.value.startsWith("~")) {series}
    check(movie.detail.contains("category memberships") && movie.detail.contains("overlap")) {movie}
    check(series.detail.contains("local catalogue records indexed")) {series}
    check(movie.value.removePrefix("~").replace(",","")=="95695") {"PCAP Movie membership estimate mismatch: $movie"}
    check(series.value.removePrefix("~").replace(",","")=="26324") {"PCAP Series membership estimate mismatch: $series"}
    val combined=CatalogCountPresentation.combinedVod(unknown)!!
    check(combined.value.replace(",","")=="101400")
    check(combined.detail.contains("mixed VOD module"))
    val exact=CatalogCountPresentation.forKind(SourceType.STALKER,Kind.MOVIE,1_200,
        CatalogCountPresentation.ProviderCounts(vod=101_400,series=26_000,movie=75_400),0L to 26_000L)
    check(exact.value.replace(",","")=="75400")
    check(exact.detail.contains("Provider-reported"))
    val local=CatalogCountPresentation.forKind(SourceType.M3U,Kind.SERIES,7,null,0L to 0L)
    check(local.value.replace(",","")=="7" && local.detail.contains("local library"))
    val live=CatalogCountPresentation.forKind(SourceType.STALKER,Kind.LIVE,5_088,unknown,0L to 0L)
    check(live.value.replace(",","")=="5088" && live.detail.contains("channels indexed"))
    println("PASS: exact module totals, estimated overlapping category totals, mixed VOD and local indexed counts remain distinct")
}

