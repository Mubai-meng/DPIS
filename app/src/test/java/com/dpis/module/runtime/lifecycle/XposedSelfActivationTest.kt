package com.dpis.module.runtime.lifecycle

import com.dpis.module.DpisApplication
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
