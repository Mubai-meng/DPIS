package io.github.kwensiu.dpis.hooks

import io.github.kwensiu.dpis.SourceSmokeTestPaths
import org.junit.Assert.assertTrue
import org.junit.Test

/** Framework callbacks need wiring anchors; policy and projection behavior have callable tests. */
class ModernViewportInstallIntentSourceTest {
    @Test
    fun viewportIntentPrecedesRegistrationAndUsesFinalExecutionPlan() {
        val modern = readMain("runtime/installation/RuntimeHookInstallation.kt")
        val eligible = modern.indexOf("if (!finalPackagePlan.shouldInstallHooks(executionPlan))")
        val event = modern.indexOf("RuntimeBridgeEvents.emitViewportInstallIntent(")
        val registration = modern.indexOf("AppProcessHookInstaller.install(", event)

        assertTrue(eligible >= 0 && eligible < event)
        assertTrue(event < registration)
        assertTrue(modern.substring(event, registration).contains("packagePlan = finalPackagePlan"))
        assertTrue(modern.substring(event, registration).contains("executionPlan = executionPlan"))
        assertTrue(modern.substring(event, registration).contains("viewportInstallIntent = viewportInstallIntent"))
    }

    private fun readMain(path: String): String =
        SourceSmokeTestPaths.read("src/main/java/io/github/kwensiu/dpis/$path")
}
