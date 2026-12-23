package io.github.kwensiu.dpis.runtime.systemserver

import io.github.kwensiu.dpis.config.PerAppDisplayConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemServerHotPathAllocationTest {
    @Test
    fun relayoutCandidatePackagesReadExplicitOwnerWithoutToString() {
        val window = OwnerWindow(FakeAttrs("com.example.app"))
        val candidates = RelayoutWindow.candidatePackages(
            "relayout-dispatch", window, emptyList<Any?>(),
        )
        assertEquals(listOf("com.example.app"), candidates)
        assertEquals(0, window.toStringCalls)
    }

    @Test
    fun displayPolicyCandidatesReadLayoutWindowArgumentOwner() {
        val policy = NoisyPolicy()
        val window = OwnerWindow(FakeAttrs("com.example.app"))
        val candidates = RelayoutWindow.candidatePackages(
            "display-policy-layout", policy, listOf(window),
        )
        assertEquals(listOf("com.example.app"), candidates)
        assertEquals(0, window.toStringCalls)
    }

    @Test
    fun ownerBearingLayoutArgumentSkipsToStringHintScan() {
        val window = OwnerWindow(FakeAttrs("com.example.app"))
        assertTrue(
            HotPathInspector.shouldInspectHotEntry(
                "display-policy-layout", "DisplayPolicy", listOf(window),
                setOf("com.example.app"),
            ),
        )
        assertFalse(
            HotPathInspector.shouldInspectHotEntry(
                "display-policy-layout", "DisplayPolicy", listOf(window),
                setOf("com.other.app"),
            ),
        )
        assertEquals(0, window.toStringCalls)
    }

    @Test
    fun resolveFromCandidatesTriesOwnersInOrderAndReportsFallback() {
        val resolved = ConfiguredPackage.resolveFromCandidates(
            listOf("com.example.stale", "com.example.configured"),
        ) { packageName ->
            if (packageName == "com.example.configured") {
                PerAppDisplayConfig(packageName, 1)
            } else {
                null
            }
        }
        assertEquals("com.example.configured", resolved.packageName)
        assertEquals("com.example.stale", resolved.fallbackFromPackage)
        assertTrue(resolved.config != null)

        val unresolved = ConfiguredPackage.resolveFromCandidates(
            listOf("com.example.stale"), { null },
        )
        assertEquals("com.example.stale", unresolved.packageName)
        assertNull(unresolved.config)
        assertNull(unresolved.fallbackFromPackage)
    }

    @Test
    fun packageNamesReadsAttrsOwnerWithoutWindowToString() {
        val window = OwnerWindow(FakeAttrs("com.example.app"))
        assertEquals("com.example.app", PackageNames.findPackageNameForTest(window))
        assertEquals(0, window.toStringCalls)
    }
}

private class OwnerWindow(
    @JvmField val mAttrs: FakeAttrs,
) {
    var toStringCalls = 0
        private set

    override fun toString(): String {
        toStringCalls++
        return "Window{u0 com.other.package/Main}"
    }
}

private class FakeAttrs(
    @JvmField val packageName: String,
)

private class NoisyPolicy {
    var toStringCalls = 0
        private set

    override fun toString(): String {
        toStringCalls++
        return "DisplayPolicy"
    }
}
