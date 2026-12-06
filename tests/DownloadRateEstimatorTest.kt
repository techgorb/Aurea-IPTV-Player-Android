import com.techgorb.iptv.nativeapp.data.DownloadRateEstimator

fun main() {
    val estimator = DownloadRateEstimator(smoothing = 0.30, staleAfterMs = 5_000L)
    estimator.reset(bytes = 500L, nowMs = 1_000L)

    val first = estimator.sample(downloadedBytes = 600L, totalBytes = 1_600L, nowMs = 2_000L)
    check(first.bytesPerSecond == 100L) { "first sample rate=${first.bytesPerSecond}" }
    check(first.etaSeconds == 10L) { "first ETA=${first.etaSeconds}" }

    val second = estimator.sample(downloadedBytes = 800L, totalBytes = 1_600L, nowMs = 3_000L)
    check(second.bytesPerSecond == 130L) { "EWMA rate=${second.bytesPerSecond}" }
    check(second.etaSeconds == 6L) { "smoothed ETA=${second.etaSeconds}" }

    val noProgress = estimator.sample(downloadedBytes = 800L, totalBytes = 1_600L, nowMs = 8_001L)
    check(noProgress.bytesPerSecond == 0L && noProgress.etaSeconds == -1L) {
        "stale sample must clear rate/ETA: $noProgress"
    }

    estimator.reset(bytes = 10_000L, nowMs = 9_000L)
    val resumed = estimator.sample(downloadedBytes = 10_500L, totalBytes = 20_500L, nowMs = 10_000L)
    check(resumed.bytesPerSecond == 500L && resumed.etaSeconds == 20L) {
        "resume must measure from the retained byte baseline: $resumed"
    }

    val resetOnBackwardsCounter = estimator.sample(downloadedBytes = 100L, totalBytes = 20_500L, nowMs = 11_000L)
    check(resetOnBackwardsCounter.bytesPerSecond == 0L && resetOnBackwardsCounter.etaSeconds == -1L) {
        "counter rollback/engine change must not create a speed spike: $resetOnBackwardsCounter"
    }

    println("DownloadRateEstimatorTest: PASS")
}
