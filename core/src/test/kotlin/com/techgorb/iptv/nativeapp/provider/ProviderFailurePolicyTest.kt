package com.techgorb.iptv.nativeapp.provider

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ProviderFailurePolicyTest {
    @Test fun typedAuthorizationFailureIsPermanentEvenWhenWrapped() {
        assertTrue(ProviderFailurePolicy.isPermanent(IOException("worker",ProviderAuthException("Stalker authorization was rejected"))))
        assertTrue(ProviderFailurePolicy.isPermanent(ProviderAuthException("Xtream authentication rejected")))
    }
    @Test fun networkAndProviderTemporaryFailuresRetry() {
        assertFalse(ProviderFailurePolicy.isPermanent(IOException("timeout")))
        assertFalse(ProviderFailurePolicy.isPermanent(IOException("Stalker returned an empty API payload")))
        assertTrue(ProviderFailurePolicy.isPermanent(IOException("Provider HTTP 403")))
    }
}
