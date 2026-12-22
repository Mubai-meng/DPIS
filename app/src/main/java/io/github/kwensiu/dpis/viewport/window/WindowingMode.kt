package io.github.kwensiu.dpis.viewport.window

/**
 * Single source of truth for turning a raw `windowingMode` integer into a [WindowMode].
 *
 * Two families of values reach this code path:
 *
 * 1. AOSP `WindowConfiguration` constants (`0..6`), stable across releases.
 * 2. ColorOS vendor extensions, verified against the OnePlus `PLK110` / ColorOS 17
 *    framework where the values are declared as:
 *    - `com.android.server.wm.ActivityMetricsLoggerExtImpl.WINDOWING_MODE_ZOOM = 100`
 *    - `com.android.server.wm.ActivityMetricsLoggerExtImpl.sWindowingModeZoomToFullscreen = 101`
 *    - `com.android.server.wm.ActivityMetricsLoggerExtImpl.sWindowingModeCompactwindow = 120`
 *
 * `OplusZoomWindowUtil.inZoomWindowMode()` and
 * `OplusCompactWindowAppManager.canOverrideConfig()` both compare against those same numbers
 * inside the app process, so `Configuration.windowConfiguration.getWindowingMode()` really does
 * surface 100/101/120 to a hooked target app.
 */
object WindowingMode {
    /** AOSP: `WINDOWING_MODE_PINNED`. */
    private const val AOSP_PINNED = 2

    /** AOSP: `WINDOWING_MODE_SPLIT_SCREEN_PRIMARY`. */
    private const val AOSP_SPLIT_PRIMARY = 3

    /** AOSP: `WINDOWING_MODE_SPLIT_SCREEN_SECONDARY`. */
    private const val AOSP_SPLIT_SECONDARY = 4

    /** AOSP: `WINDOWING_MODE_FREEFORM`. */
    private const val AOSP_FREEFORM = 5

    /** AOSP: `WINDOWING_MODE_MULTI_WINDOW`. */
    private const val AOSP_MULTI_WINDOW = 6

    /** ColorOS zoom / floating small window. */
    const val COLOROS_ZOOM = 100

    /** ColorOS zoom task while it animates to fullscreen. */
    const val COLOROS_ZOOM_TO_FULLSCREEN = 101

    /** ColorOS compact window. */
    const val COLOROS_COMPACT = 120

    /**
     * True for anything that is not `WINDOWING_MODE_UNDEFINED` (0) or
     * `WINDOWING_MODE_FULLSCREEN` (1). Covers AOSP and ColorOS values alike.
     */
    @JvmStatic
    fun isWindowed(windowingMode: Int): Boolean = windowingMode > 1

    /** Maps a raw windowing mode to the coarse [WindowMode] label. */
    @JvmStatic
    fun classify(windowingMode: Int): WindowMode = when (windowingMode) {
        COLOROS_ZOOM, COLOROS_ZOOM_TO_FULLSCREEN -> WindowMode.SMALL_WINDOW
        COLOROS_COMPACT -> WindowMode.COMPACT
        AOSP_FREEFORM -> WindowMode.FREEFORM
        AOSP_PINNED, AOSP_SPLIT_PRIMARY, AOSP_SPLIT_SECONDARY, AOSP_MULTI_WINDOW ->
            WindowMode.SPLIT_SCREEN
        else -> WindowMode.UNKNOWN
    }

    /**
     * Evidence label matching [classify]. ColorOS values get their own evidence so
     * diagnostics can tell a vendor small window apart from an AOSP split screen.
     */
    @JvmStatic
    fun evidenceFor(windowingMode: Int): WindowScopeEvidence = when (windowingMode) {
        COLOROS_ZOOM, COLOROS_ZOOM_TO_FULLSCREEN -> WindowScopeEvidence.COLOROS_ZOOM_WINDOW
        COLOROS_COMPACT -> WindowScopeEvidence.COLOROS_COMPACT_WINDOW
        else -> WindowScopeEvidence.PLATFORM_WINDOWING_MODE
    }
}
