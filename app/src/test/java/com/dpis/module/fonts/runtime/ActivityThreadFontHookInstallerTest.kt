package com.dpis.module.fonts.runtime

import android.content.res.Configuration
import com.dpis.module.FakePrefs
import com.dpis.module.config.DpisConfigStore
import com.dpis.module.diagnostics.DpisLog
import com.dpis.module.fonts.diagnostics.DebugStatsReporter
import com.dpis.module.fonts.runtime.FontApplyMode
import com.dpis.module.runtime.font.ActivityThreadFontHookInstaller
import com.dpis.module.runtime.font.ResourcesFontScheduler
import java.nio.file.Files
import java.nio.file.Path
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ActivityThreadFontHookInstallerTest {
    private var savedLoggingEnabled = false

    @Before
    fun setUp() {
        savedLoggingEnabled = DpisLog.isLoggingEnabled()
        DpisLog.setLoggingEnabled(true)
        DebugStatsReporter.resetForTest()
        ResourcesFontScheduler.clearForTest()
    }

    @After
    fun tearDown() {
        DpisLog.setLoggingEnabled(savedLoggingEnabled)
        DebugStatsReporter.resetForTest()
        ResourcesFontScheduler.clearForTest()
    }

    @Test
    fun applyFontScaleToBindDataUsesPerAppFontPercent() {
        val store = DpisConfigStore(FakePrefs()).apply {
            setTargetFontScalePercent("com.max.xiaoheihe", 150)
        }
        val bindData = FakeBindData().apply { config.fontScale = 1.0f }

        val changed = ActivityThreadFontHookInstaller.applyFontScaleToBindData(
            bindData, "com.max.xiaoheihe", store,
        )

        assertTrue(changed)
        assertEquals(1.5f, bindData.config.fontScale, 0.0001f)
        assertEquals(0, DebugStatsReporter.debugTotalEvents())
    }

    @Test
    fun applyFontScaleToBindDataReturnsFalseWhenNoFontConfig() {
        val store = DpisConfigStore(FakePrefs())
        val bindData = FakeBindData().apply { config.fontScale = 1.0f }

        val changed = ActivityThreadFontHookInstaller.applyFontScaleToBindData(
            bindData, "com.max.xiaoheihe", store,
        )

        assertFalse(changed)
        assertEquals(1.0f, bindData.config.fontScale, 0.0001f)
    }

    @Test
    fun applyFontScaleToConfigurationRestoresTargetAfterConfigDispatch() {
        val store = DpisConfigStore(FakePrefs())
        store.setTargetFontScalePercent("com.example.app", 130)
        store.setTargetFontApplyMode("com.example.app", FontApplyMode.SYSTEM_EMULATION)

        val config = Configuration()
        // A later config-dispatch re-delivers the system base after the launch-time write.
        config.fontScale = 1.2f

        val changed = ActivityThreadFontHookInstaller.applyFontScaleToConfiguration(
            config, "com.example.app", store, "activity-thread-config",
        )

        assertTrue(changed)
        assertEquals(1.3f, config.fontScale, 0.0001f)
    }

    @Test
    fun applyFontScaleToConfigurationFollowsSuppressedResourcesValue() {
        val store = DpisConfigStore(FakePrefs())
        store.setTargetFontScalePercent("com.example.app", 130)
        store.setTargetFontApplyMode("com.example.app", FontApplyMode.SYSTEM_EMULATION)

        // The Resources route already observed base * target and pinned the package to it. The
        // configuration re-assert must keep that pinned value instead of forcing the raw target,
        // otherwise the two writers disagree and the split returns in the other direction.
        val scope = Any()
        ResourcesFontScheduler.observeResourcesFontScale(scope, "com.example.app", 1.2f, 1.3f)
        ResourcesFontScheduler.observeResourcesFontScale(scope, "com.example.app", 1.56f, 1.3f)

        val config = Configuration()
        config.fontScale = 1.2f

        val changed = ActivityThreadFontHookInstaller.applyFontScaleToConfiguration(
            config, "com.example.app", store, "activity-thread-config",
        )

        assertTrue(changed)
        assertEquals(1.56f, config.fontScale, 0.0001f)
    }

    @Test
    fun applyFontScaleToConfigurationLeavesCompatModeConfigurationAlone() {
        val store = DpisConfigStore(FakePrefs())
        store.setTargetFontScalePercent("com.example.app", 130)
        store.setTargetFontApplyMode("com.example.app", FontApplyMode.FIELD_REWRITE)

        val config = Configuration()
        config.fontScale = 1.2f

        val changed = ActivityThreadFontHookInstaller.applyFontScaleToConfiguration(
            config, "com.example.app", store, "activity-thread-config",
        )

        assertFalse("compat mode owns text sizes in-process, not the framework config", changed)
        assertEquals(1.2f, config.fontScale, 0.0001f)
    }

    @Test
    fun bindOverrideIsReportedOnlyAfterApplicationBindCompletes() {
        val source = Files.readString(Path.of("src/main/java/com/dpis/module/runtime/font/ActivityThreadFontHookInstaller.java"))
        val proceed = source.indexOf("Object result = chain.proceed();")
        val report = source.indexOf("DebugStatsReporter.record(", proceed)

        assertTrue(proceed >= 0 && report > proceed)
    }

    private class FakeBindData {
        @Suppress("unused")
        @JvmField
        val config = Configuration()
    }
}
