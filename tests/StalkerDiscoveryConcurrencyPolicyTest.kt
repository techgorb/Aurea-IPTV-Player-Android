package com.techgorb.iptv.nativeapp.data

object StalkerDiscoveryConcurrencyPolicyTest {
    @JvmStatic fun main(args: Array<String>) {
        check(StalkerDiscoveryConcurrencyPolicy.next(3, 8, 0, 900) == 4)
        check(StalkerDiscoveryConcurrencyPolicy.next(4, 8, 0, 900) == 5)
        check(StalkerDiscoveryConcurrencyPolicy.next(5, 8, 0, 900) == 5)
        check(StalkerDiscoveryConcurrencyPolicy.next(5, 8, 2, 900) == 4)
        check(StalkerDiscoveryConcurrencyPolicy.next(3, 8, 0, 4200) == 2)
        check(StalkerDiscoveryConcurrencyPolicy.next(2, 8, 4, 500) == 2)
        check(StalkerDiscoveryConcurrencyPolicy.next(3, 8, 1, 1800) == 3)
        check(StalkerDiscoveryConcurrencyPolicy.next(1, 8, 0, 900) == 3)
        println("Stalker adaptive discovery concurrency: PASS (8 cases)")
    }
}
