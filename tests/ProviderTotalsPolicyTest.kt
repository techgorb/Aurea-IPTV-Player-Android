import com.techgorb.iptv.nativeapp.data.ProviderTotalsPolicy

fun main() {
    check(!ProviderTotalsPolicy.isIndependentDedicatedTotal(false,101_400,101_400)) {"Aliased mixed VOD module must not be called exact Movie/Series"}
    check(ProviderTotalsPolicy.isIndependentDedicatedTotal(true,101_400,75_400))
    check(ProviderTotalsPolicy.isIndependentDedicatedTotal(true,101_400,101_400))
    check(ProviderTotalsPolicy.isIndependentDedicatedTotal(false,null,22_000))
    check(!ProviderTotalsPolicy.isIndependentDedicatedTotal(false,101_400,null))
    println("PASS: dedicated provider module totals are trusted only with independent routes or a distinct/only available module total")
}
