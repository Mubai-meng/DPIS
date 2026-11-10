package com.dpis.module.viewport

import com.dpis.module.viewport.window.WindowMode
import com.dpis.module.viewport.window.WindowScopeDecision
import com.dpis.module.viewport.window.WindowScopeDetector
import com.dpis.module.viewport.window.WindowScopeEvidence
import com.dpis.module.viewport.window.WindowScopeInput
import com.dpis.module.viewport.window.WindowScopeKind
import com.dpis.module.viewport.window.WindowScopeResolver
import com.dpis.module.viewport.window.WindowingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowScopeResolverTest {
    @Test
    fun additionalDetectorCanBeRegisteredWithoutChangingResolverApi() {
        try {
            WindowScopeResolver.register(object : WindowScopeDetector {
                override fun detect(input: WindowScopeInput): WindowScopeDecision =
                    WindowScopeDecision(WindowScopeKind.WINDOW, WindowScopeEvidence.PLATFORM_BOUNDS)
            })

            val decision = WindowScopeResolver.resolve(null)

            assertEquals(WindowScopeKind.WINDOW, decision.kind)
            assertEquals(WindowScopeEvidence.PLATFORM_BOUNDS, decision.evidence)
        } finally {
            WindowScopeResolver.resetForTest()
        }
    }

    @Test
    fun colorOsTaskEvidenceIsPreferredWhenAvailable() {
        val decision = WindowScopeResolver.resolve(null, ColorOsTask(5))

        assertEquals(WindowScopeKind.WINDOW, decision.kind)
        assertEquals(WindowScopeEvidence.PLATFORM_WINDOWING_MODE, decision.evidence)
        assertEquals(WindowMode.FREEFORM, decision.mode)
        assertTrue(ViewportConfigurationScope.isWindowScoped(null, ColorOsTask(5)))
    }

    @Test
    fun colorOsZoomWindowIsClassifiedAsSmallWindow() {
        val task = ColorOsTask(WindowingMode.COLOROS_ZOOM)
        val decision = WindowScopeResolver.resolve(null, task)

        assertEquals(WindowScopeKind.WINDOW, decision.kind)
        assertEquals(WindowScopeEvidence.COLOROS_ZOOM_WINDOW, decision.evidence)
        assertEquals(WindowMode.SMALL_WINDOW, decision.mode)
        assertTrue(ViewportConfigurationScope.isWindowScoped(null, task))
    }

    @Test
    fun colorOsZoomToFullscreenStillCountsAsSmallWindow() {
        val decision =
            WindowScopeResolver.resolve(null, ColorOsTask(WindowingMode.COLOROS_ZOOM_TO_FULLSCREEN))

        assertEquals(WindowScopeEvidence.COLOROS_ZOOM_WINDOW, decision.evidence)
        assertEquals(WindowMode.SMALL_WINDOW, decision.mode)
    }

    @Test
    fun colorOsCompactWindowIsClassifiedAsCompact() {
        val task = ColorOsTask(WindowingMode.COLOROS_COMPACT)
        val decision = WindowScopeResolver.resolve(null, task)

        assertEquals(WindowScopeKind.WINDOW, decision.kind)
        assertEquals(WindowScopeEvidence.COLOROS_COMPACT_WINDOW, decision.evidence)
        assertEquals(WindowMode.COMPACT, decision.mode)
        assertTrue(ViewportConfigurationScope.isWindowScoped(null, task))
    }

    @Test
    fun fullscreenTaskIsNotWindowScoped() {
        assertFalse(ViewportConfigurationScope.isWindowScoped(null, ColorOsTask(1)))
    }

    @Test
    fun windowingModeClassificationMatchesPlatformAndVendorConstants() {
        assertEquals(WindowMode.SMALL_WINDOW, WindowingMode.classify(100))
        assertEquals(WindowMode.SMALL_WINDOW, WindowingMode.classify(101))
        assertEquals(WindowMode.COMPACT, WindowingMode.classify(120))
        assertEquals(WindowMode.FREEFORM, WindowingMode.classify(5))
        assertEquals(WindowMode.SPLIT_SCREEN, WindowingMode.classify(3))
        assertEquals(WindowMode.SPLIT_SCREEN, WindowingMode.classify(4))
        assertEquals(WindowMode.UNKNOWN, WindowingMode.classify(1))
        assertEquals(WindowMode.UNKNOWN, WindowingMode.classify(0))

        assertFalse(WindowingMode.isWindowed(0))
        assertFalse(WindowingMode.isWindowed(1))
        assertTrue(WindowingMode.isWindowed(100))
        assertTrue(WindowingMode.isWindowed(101))
        assertTrue(WindowingMode.isWindowed(120))
    }

    @Test
    fun missingConfigurationAndTaskRemainUnknown() {
        val decision = WindowScopeResolver.resolve(null)

        assertEquals(WindowScopeKind.UNKNOWN, decision.kind)
        assertEquals(null, decision.evidence)
    }

    private class ColorOsTask(private val windowingMode: Int) {
        @Suppress("unused")
        fun getWindowingMode(): Int = windowingMode
    }
}
