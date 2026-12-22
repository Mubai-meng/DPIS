package io.github.kwensiu.dpis.appconfig

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XposedConfigReadinessTest {
    @Test
    fun modernRequiresRemoteConfigurationDeliverySignal() {
        assertTrue(XposedConfigReadiness.isReady("modern", true))
        assertFalse(XposedConfigReadiness.isReady("modern", false))
        assertFalse(XposedConfigReadiness.isReady("legacy", true))
        assertFalse(XposedConfigReadiness.isReady("unknown", true))
    }
}
