package com.dpis.module.runtime.font

import android.util.TypedValue
import com.dpis.module.fonts.hookdomain.FontHookArbitration.FontDomainPlan

/** Pure routing decisions shared by the TextView and Paint hook installers. */
internal object TextSizePolicy {
    /**
     * Units that carry an absolute pixel-equivalent size. Hoisted out of
     * [shouldForceTextUnit] because that helper runs on every
     * `TextView.setTextSize` call and the inline `setOf` allocated per call.
     */
    private val ABSOLUTE_SIZE_UNITS = intArrayOf(
        TypedValue.COMPLEX_UNIT_PX,
        TypedValue.COMPLEX_UNIT_DIP,
        TypedValue.COMPLEX_UNIT_PT,
        TypedValue.COMPLEX_UNIT_IN,
        TypedValue.COMPLEX_UNIT_MM,
    )

    fun shouldForceTextUnit(unit: Int, domainPlan: FontDomainPlan?): Boolean {
        if (unit == TypedValue.COMPLEX_UNIT_SP) {
            return domainPlan == null || domainPlan.textViewSpRewriteEnabled
        }
        return shouldRewriteAbsoluteTextSize(domainPlan) && ABSOLUTE_SIZE_UNITS.contains(unit)
    }

    fun shouldRewriteAbsoluteTextSize(domainPlan: FontDomainPlan?): Boolean =
        domainPlan == null || domainPlan.textViewAbsoluteRewriteEnabled

    fun shouldInstallCurrentPxTextViewFallbacks(domainPlan: FontDomainPlan?): Boolean =
        domainPlan == null || domainPlan.textViewCurrentPxFallbackEnabled

    fun isTargetPercentActive(targetPercent: Int?): Boolean =
        targetPercent != null && targetPercent > 0 && targetPercent != 100

    fun isScaleFactorActive(factor: Float): Boolean = factor > 0f && factor != 1.0f
}
