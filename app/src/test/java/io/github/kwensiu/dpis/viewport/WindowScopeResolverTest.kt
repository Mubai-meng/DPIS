package io.github.kwensiu.dpis.viewport

import android.graphics.Rect
import io.github.kwensiu.dpis.viewport.window.WindowMode
import io.github.kwensiu.dpis.viewport.window.WindowScopeDecision
import io.github.kwensiu.dpis.viewport.window.WindowScopeDetector
import io.github.kwensiu.dpis.viewport.window.WindowScopeEvidence
import io.github.kwensiu.dpis.viewport.window.WindowScopeInput
import io.github.kwensiu.dpis.viewport.window.WindowScopeKind
import io.github.kwensiu.dpis.viewport.window.WindowScopeResolver
import io.github.kwensiu.dpis.viewport.window.WindowingMode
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
    fun inconclusiveActualBoundsKeepVendorTaskEvidence() {
        val bounds = Rect().apply {
            left = 0
            top = 0
            right = 1080
            bottom = 2376
        }
        val decision = WindowScopeResolver.resolve(
            android.content.res.Configuration().apply {
                screenWidthDp = 360
                screenHeightDp = 792
                smallestScreenWidthDp = 360
                densityDpi = 480
            },
            ColorOsTask(),
            bounds,
        )

        // Bounds that prove neither a smaller window nor a display match must not
        // suppress the ordered detector chain. The platform windowing mode (5)
        // now carries the vendor evidence after TaskUtils was removed on ColorOS 17.
        assertEquals(WindowScopeKind.WINDOW, decision.kind)
        assertEquals(WindowScopeEvidence.PLATFORM_WINDOWING_MODE, decision.evidence)
        assertEquals(WindowMode.FREEFORM, decision.mode)
    }

    @Test
    fun actualBoundsThatProveANarrowerWindowWinOverVendorTaskEvidence() {
        try {
            // Configuration-based bounds are unavailable in the JVM harness, so a
            // detector stands in for the platform evidence that would classify a
            // narrower surface as a window.
            WindowScopeResolver.register(object : WindowScopeDetector {
                override fun detect(input: WindowScopeInput): WindowScopeDecision? =
                    input.actualWindowBounds?.let {
                        WindowScopeDecision(
                            WindowScopeKind.WINDOW,
                            WindowScopeEvidence.ACTUAL_WINDOW_BOUNDS,
                        )
                    }
            })
            val bounds = Rect().apply {
                left = 0
                top = 0
                right = 640
                bottom = 1200
            }

            val decision = WindowScopeResolver.resolve(null, ColorOsTask(), bounds)

            assertEquals(WindowScopeKind.WINDOW, decision.kind)
            assertEquals(WindowScopeEvidence.ACTUAL_WINDOW_BOUNDS, decision.evidence)
        } finally {
            WindowScopeResolver.resetForTest()
        }
    }

    @Test
    fun actualWindowBoundsArePassedToScopeDetector() {
        try {
            WindowScopeResolver.register(object : WindowScopeDetector {
                override fun detect(input: WindowScopeInput): WindowScopeDecision {
                    val bounds = input.actualWindowBounds
                    assertEquals(104, bounds?.left)
                    assertEquals(274, bounds?.top)
                    assertEquals(1184, bounds?.right)
                    assertEquals(2194, bounds?.bottom)
                    return WindowScopeDecision(
                        WindowScopeKind.WINDOW,
                        WindowScopeEvidence.ACTUAL_WINDOW_BOUNDS,
                    )
                }
            })

            val actualBounds = Rect().apply {
                left = 104
                top = 274
                right = 1184
                bottom = 2194
            }
            val decision = WindowScopeResolver.resolve(
                android.content.res.Configuration(),
                null,
                actualBounds,
            )

            assertEquals(WindowScopeKind.WINDOW, decision.kind)
            assertEquals(WindowScopeEvidence.ACTUAL_WINDOW_BOUNDS, decision.evidence)
        } finally {
            WindowScopeResolver.resetForTest()
        }
    }

    @Test
    fun sourceSnapshotPreservesUnknownScopeInsteadOfAssumingDisplay() {
        val snapshot = ViewportSourceSnapshot.fromConfiguration(
            "test",
            android.content.res.Configuration(),
            null,
        )

        assertEquals(ViewportSourceSnapshot.SCOPE_UNKNOWN, snapshot?.scope)
    }

    @Test
    fun missingConfigurationAndTaskRemainUnknown() {
        val decision = WindowScopeResolver.resolve(null)

        assertEquals(WindowScopeKind.UNKNOWN, decision.kind)
        assertEquals(null, decision.evidence)
    }

    private class ColorOsTask(private val windowingMode: Int = 5) {
        @Suppress("unused")
        fun getWindowingMode(): Int = windowingMode
    }
}
