package com.techgorb.iptv.nativeapp.data

/** Conservative adaptive fan-out for first-page Stalker category discovery.
 * It increases only when requests are consistently quick and reliable, and
 * backs off when the portal/network is slow or requests are failing.
 */
object StalkerDiscoveryConcurrencyPolicy {
    const val MIN = 2
    const val INITIAL = 3
    const val MAX = 5

    fun next(current: Int, attempts: Int, failures: Int, averageLatencyMs: Long): Int {
        val bounded = current.coerceIn(MIN, MAX)
        if (attempts <= 0) return bounded
        val failureRate = failures.toDouble() / attempts.toDouble()
        return when {
            failureRate >= 0.15 || averageLatencyMs >= 3_500L -> (bounded - 1).coerceAtLeast(MIN)
            failureRate <= 0.05 && averageLatencyMs in 1L..1_400L -> (bounded + 1).coerceAtMost(MAX)
            else -> bounded
        }
    }
}
