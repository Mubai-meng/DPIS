package io.github.kwensiu.dpis.runtime.lifecycle

import io.github.kwensiu.dpis.DpisApplication
import org.junit.Assert.assertFalse
import org.junit.Test

class XposedSelfActivationTest {
    @Test
    fun otherPackageDoesNotMarkCurrentAppProcessActivated() {
        DpisApplication.clearXposedSelfLoadedForTest()

        XposedSelfActivation.markIfSelfPackage(
            "com.example.target",
            javaClass.classLoader,
            "test",
        )

        assertFalse(DpisApplication.isXposedSelfLoaded())
    }
}
