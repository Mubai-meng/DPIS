package io.github.kwensiu.dpis.hooks

import io.github.kwensiu.dpis.SourceSmokeTestPaths
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemScopeCoordinatorSourceTest {
    @Test
    fun effectiveStateUsesSharedResolverWithoutFlavorFallback() {
        val source = read("src/main/java/io/github/kwensiu/dpis/hooks/SystemScopeCoordinator.kt")

        assertTrue(source.contains("fun resolveSystemHookEffectiveEnabled("))
        assertTrue(source.contains("SystemHookEffectiveView.resolve("))
        assertFalse(source.contains("BuildConfig.FLAVOR"))
        assertFalse(source.contains("legacyFlavor"))
    }

    @Test
    fun requestScopeUsesSharedGateAndFinishesEveryOutcome() {
        val source = read("src/main/java/io/github/kwensiu/dpis/hooks/SystemScopeCoordinator.kt")

        assertTrue(source.contains("ScopeRequestGate.shared().tryStart"))
        assertTrue(source.contains("R.string.scope_request_pending"))
        assertTrue(source.contains("service.requestScope(listOf(packageName)"))
        assertTrue(source.contains("request.finish(\"approved\")"))
        assertTrue(source.contains("request.finish(\"failed\")"))
        assertTrue(source.contains("request.finish(\"exception\")"))
        assertTrue(source.contains("onRequestFinished?.run()"))
    }

    private fun read(relativePath: String) = SourceSmokeTestPaths.read(relativePath)
        .replace("\r\n", "\n")
}
