package io.github.kwensiu.dpis.runtime.font

import io.github.kwensiu.dpis.fonts.runtime.FontApplyMode
import io.github.kwensiu.dpis.viewport.EffectiveModeResolver

/**
 * `Settings.System.font_scale` is the source value the system persists, and it is what an app
 * reads when it reports "follow system font size". System emulation rewrites only the framework
 * copies (`Configuration.fontScale`, `DisplayMetrics.scaledDensity`), so a target app can render
 * at the DPIS target while still reporting the system base to itself.
 *
 * This policy decides the source value the target process should observe, and whether a write
 * back to that key must be swallowed.
 */
object SystemFontValueSync {
    const val FONT_SCALE_KEY = "font_scale"

    @JvmStatic
    fun isFontScaleKey(name: String?): Boolean = FONT_SCALE_KEY == name

    /**
     * Sync is limited to system emulation.
     *
     * Compat mode deliberately leaves `Configuration.fontScale` at the system base and rewrites
     * text sizes inside the app process. Reporting the target through Settings there would let an
     * app derive its own size from the target value and then be scaled again by the field routes,
     * so compat keeps the source value untouched.
     *
     * A 100% target is not special-cased: it is a real target that may differ from the system
     * base, and the framework copies already follow it.
     */
    @JvmStatic
    fun resolveTargetFactor(
        mode: String?,
        percent: Int?,
        systemServerHooksEnabled: Boolean,
    ): Float? {
        if (percent == null || percent <= 0) {
            return null
        }
        val effectiveMode = EffectiveModeResolver.resolveFontMode(mode, systemServerHooksEnabled)
        if (effectiveMode != FontApplyMode.SYSTEM_EMULATION) {
            return null
        }
        return percent / 100.0f
    }

    @JvmStatic
    fun formatValue(factor: Float): String = factor.toString()
}
