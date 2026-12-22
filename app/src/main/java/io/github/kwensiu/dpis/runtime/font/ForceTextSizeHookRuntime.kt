package io.github.kwensiu.dpis.runtime.font

import android.util.DisplayMetrics
import android.util.TypedValue
import android.widget.TextView
import io.github.kwensiu.dpis.config.DpisConfigStore
import io.github.kwensiu.dpis.diagnostics.DpisLog
import io.github.kwensiu.dpis.fonts.runtime.FieldRewriteMath
import io.github.kwensiu.dpis.fonts.runtime.MutationScheduler
import io.github.kwensiu.dpis.fonts.hookdomain.Arbitration
import io.github.kwensiu.dpis.fonts.hookdomain.Arbitration.FontDomainPlan
import io.github.kwensiu.dpis.fonts.hookdomain.Registry
import io.github.kwensiu.dpis.runtime.ProcessScopedInstallGate
import io.github.kwensiu.dpis.runtime.font.ForceTextSizeDiagnostics.bridgeLog
import io.github.kwensiu.dpis.runtime.font.ForceTextSizeDiagnostics.buildFontLogKey
import io.github.kwensiu.dpis.runtime.font.ForceTextSizeDiagnostics.logIfChanged
import io.github.kwensiu.dpis.runtime.font.ForceTextSizeDiagnostics.verboseFontLogsEnabled
import io.github.kwensiu.dpis.runtime.font.PaintTextSizeFallbackHookInstaller.resolveFieldRewriteTargetPercent
import io.github.kwensiu.dpis.runtime.hooks.HookBackend
import io.github.kwensiu.dpis.runtime.hooks.HookCapabilities
import io.github.kwensiu.dpis.runtime.hooks.HookCapabilitiesResolver

object ForceTextSizeHookRuntime {
    private const val HOOK_ID_TEXTVIEW_SET_TEXT_SIZE_WITH_UNIT = "textview_set_text_size_with_unit"
    private const val HOOK_ID_TEXTVIEW_SET_TEXT_SIZE_DEFAULT_SP =
        "textview_set_text_size_default_sp"
    private const val HOOK_ID_TEXTVIEW_SET_TEXT = "textview_set_text"
    private const val HOOK_ID_TEXTVIEW_ATTACH = "textview_on_attached_to_window"
    private const val HOOK_ID_TEXTVIEW_SET_TEXT_APPEARANCE_CONTEXT =
        "textview_set_text_appearance_context"
    private const val HOOK_ID_TEXTVIEW_SET_TEXT_APPEARANCE_RES = "textview_set_text_appearance_res"
    private const val HOOK_ID_PAINT_SET_TEXT_SIZE = "paint_set_text_size"
    private const val HOOK_ID_TEXTPAINT_SET_TEXT_SIZE = "textpaint_set_text_size"

    private var installedPid: Int
        get() = TextSizeRuntimeState.installedPid
        set(value) { TextSizeRuntimeState.installedPid = value }
    internal val INTERNAL_UPDATE get() = TextSizeRuntimeState.internalUpdate
    internal val INTERNAL_TEXT_UPDATE get() = TextSizeRuntimeState.internalTextUpdate
    private val TEXT_VIEW_SET_TEXT_SIZE_DEPTH get() = TextSizeRuntimeState.textViewSetTextSizeDepth
    @JvmStatic
    fun resetForHotReload() {
        installedPid = -1
        clearThreadLocalState()
        ForceTextSizeTargets.resetForHotReload()
        ForceTextSizeDiagnostics.resetForHotReload()
        MutationScheduler.resetForHotReload()
    }

    /** Clears hook-local state before a hot reload can reuse this process thread.  */
    private fun clearThreadLocalState() {
        INTERNAL_UPDATE.remove()
        INTERNAL_TEXT_UPDATE.remove()
        TEXT_VIEW_SET_TEXT_SIZE_DEPTH.remove()
    }

    @Throws(ReflectiveOperationException::class)
    fun install(
        xposed: HookBackend,
        packageName: String,
        store: DpisConfigStore?,
        domainPlan: FontDomainPlan?
    ) {
        install(
            xposed,
            packageName,
            store,
            domainPlan,
            HookCapabilitiesResolver.fromBackend(xposed)
        )
    }

    @JvmStatic
    @Throws(ReflectiveOperationException::class)
    fun install(
        xposed: HookBackend,
        packageName: String,
        store: DpisConfigStore?,
        domainPlan: FontDomainPlan? = Arbitration.resolveDomainPlan(
            fontScaleEnabled = true,
            fieldRewriteEnabled = true,
        ),
        apiCapabilities: HookCapabilities = HookCapabilitiesResolver.fromBackend(xposed)
    ) {
        if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) {
            return
        }
        synchronized(ForceTextSizeHookRuntime::class.java) {
            val baseTargetPercent =
                if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) {
                    null
                } else {
                    resolveFieldRewriteTargetPercent(store, packageName)
                } ?: return
            val spTargetPercent = FontScaleOverride.resolveDomainScalePercent(
                store,
                packageName,
                Registry.ID_TEXTVIEW_SP_REWRITE,
            ) ?: baseTargetPercent
            val absoluteTargetPercent = FontScaleOverride.resolveDomainScalePercent(
                store,
                packageName,
                Registry.ID_TEXTVIEW_ABSOLUTE_REWRITE,
            ) ?: baseTargetPercent
            val currentPxTargetPercent = FontScaleOverride.resolveDomainScalePercent(
                store,
                packageName,
                Registry.ID_TEXTVIEW_CURRENT_PX_FALLBACK,
            ) ?: baseTargetPercent
            val paintTargetPercent = FontScaleOverride.resolveDomainScalePercent(
                store,
                packageName,
                Registry.ID_PAINT_TEXT_SIZE_FALLBACK,
            ) ?: baseTargetPercent
            val spFactor = TextSizePolicy.factorForTargetPercent(spTargetPercent)
            val absoluteFactor = TextSizePolicy.factorForTargetPercent(absoluteTargetPercent)
            val currentPxFactor = TextSizePolicy.factorForTargetPercent(currentPxTargetPercent)
            val paintFactor = TextSizePolicy.factorForTargetPercent(paintTargetPercent)
            val currentPxActive = TextSizePolicy.isScaleFactorActive(currentPxFactor)
            val paintActive = TextSizePolicy.isScaleFactorActive(paintFactor)
            val installCurrentPxFallbacks = currentPxActive &&
                TextSizePolicy.shouldInstallCurrentPxTextViewFallbacks(domainPlan)
            val installPaintFallback = paintActive &&
                (domainPlan == null || domainPlan.paintFallbackEnabled)
            verboseFontLogsEnabled = isVerboseFontLogsEnabled(store)
            val bootClassLoader = ClassLoader.getSystemClassLoader()
            val textViewClass = Class.forName("android.widget.TextView", false, bootClassLoader)
            TextViewTextSizeHookInstaller.install(
                xposed,
                textViewClass,
                spFactor,
                spTargetPercent,
                absoluteFactor,
                absoluteTargetPercent,
                packageName,
                domainPlan,
                apiCapabilities
            )
            if (installCurrentPxFallbacks) {
                installTextAppearanceHooks(
                    xposed,
                    textViewClass,
                    currentPxFactor,
                    currentPxTargetPercent,
                    packageName,
                    domainPlan,
                    apiCapabilities
                )
                installTextViewAttachHook(
                    xposed,
                    textViewClass,
                    currentPxFactor,
                    currentPxTargetPercent,
                    packageName,
                    domainPlan,
                    apiCapabilities
                )
            } else if (currentPxActive) {
                logIfChanged(
                    buildFontLogKey(packageName, "textview-current-px-fallback-suppressed"),
                    "DPIS_FONT TextView current-px fallbacks suppressed: reason="
                            + domainPlan!!.reason
                )
            }
            if (installPaintFallback) {
                installPaintTextSizeHooks(
                    xposed,
                    paintFactor,
                    paintTargetPercent,
                    packageName,
                    apiCapabilities
                )
            } else if (paintActive) {
                // Paint/TextPaint cannot reliably tell whether incoming sizes were already
                // handled by Resources, WebView, or TextView domains, so keep it as a last fallback.
                logIfChanged(
                    buildFontLogKey(packageName, "paint-fallback-suppressed"),
                    "DPIS_FONT Paint/TextPaint fallback suppressed: reason="
                            + domainPlan!!.reason
                )
            }
            if (installCurrentPxFallbacks) {
                installExpressionTextSetTextHook(
                    xposed,
                    textViewClass,
                    currentPxFactor,
                    currentPxTargetPercent,
                    packageName,
                    domainPlan,
                    apiCapabilities
                )
            }
            installedPid = ProcessScopedInstallGate.currentPid()
            DpisLog.i("ForceTextSize hook ready, paintFallback=$installPaintFallback")
            bridgeLog(
                xposed, ("DPIS_FONT ForceTextSize hook ready: package=" + packageName
                        + ", hookIds="
                        + HOOK_ID_TEXTVIEW_SET_TEXT_SIZE_WITH_UNIT + ","
                        + HOOK_ID_TEXTVIEW_SET_TEXT_SIZE_DEFAULT_SP + ","
                        + HOOK_ID_TEXTVIEW_SET_TEXT + ","
                        + HOOK_ID_TEXTVIEW_ATTACH + ","
                        + HOOK_ID_TEXTVIEW_SET_TEXT_APPEARANCE_CONTEXT + ","
                        + HOOK_ID_TEXTVIEW_SET_TEXT_APPEARANCE_RES + ","
                        + HOOK_ID_PAINT_SET_TEXT_SIZE + ","
                        + HOOK_ID_TEXTPAINT_SET_TEXT_SIZE)
            )
        }
    }

    @Throws(ReflectiveOperationException::class)
    private fun installPaintTextSizeHooks(
        xposed: HookBackend,
        factor: Float,
        targetPercent: Int?,
        packageName: String?,
        apiCapabilities: HookCapabilities
    ) {
        PaintTextSizeHookInstaller.installPaintTextSizeHooks(xposed, factor, targetPercent, packageName, apiCapabilities)
    }

    @JvmStatic
    internal fun resolvePaintFallbackDecisionForTest(
        paint: Any?,
        incomingPx: Float,
        currentPx: Float,
        factor: Float,
        strongerDomainOwns: Boolean
    ): MutationScheduler.Decision = PaintTextSizeHookInstaller.resolvePaintFallbackDecisionForTest(
        paint, incomingPx, currentPx, factor, strongerDomainOwns
    )

    private fun installTextViewAttachHook(
        xposed: HookBackend,
        textViewClass: Class<*>,
        factor: Float,
        targetPercent: Int?,
        packageName: String?,
        domainPlan: FontDomainPlan?,
        apiCapabilities: HookCapabilities
    ) {
        TextViewAttachHookInstaller.install(xposed, textViewClass, factor, targetPercent, packageName, domainPlan, apiCapabilities)
    }

    private fun installExpressionTextSetTextHook(
        xposed: HookBackend,
        textViewClass: Class<*>,
        factor: Float,
        targetPercent: Int?,
        packageName: String?,
        domainPlan: FontDomainPlan?,
        apiCapabilities: HookCapabilities
    ) {
        TextViewSetTextHookInstaller.install(xposed, textViewClass, factor, targetPercent, packageName, domainPlan, apiCapabilities)
    }

    private fun installTextAppearanceHooks(
        xposed: HookBackend,
        textViewClass: Class<*>,
        factor: Float,
        targetPercent: Int?,
        packageName: String?,
        domainPlan: FontDomainPlan?,
        apiCapabilities: HookCapabilities
    ) {
        TextViewAppearanceHookInstaller.installTextAppearanceHooks(xposed, textViewClass, factor, targetPercent, packageName, domainPlan, apiCapabilities)
    }

    internal val isInsideTextViewSetTextSize: Boolean
        get() = TEXT_VIEW_SET_TEXT_SIZE_DEPTH.get()!! > 0

    /** Preserves nested hook depth while allowing the original call to proceed.  */
    @Throws(Throwable::class)
    internal fun proceedInsideTextViewSetTextSize(chain: HookBackend.Chain): Any? {
        val depth = TEXT_VIEW_SET_TEXT_SIZE_DEPTH.get()!!
        TEXT_VIEW_SET_TEXT_SIZE_DEPTH.set(depth + 1)
        try {
            return chain.proceed()
        } finally {
            if (depth == 0) {
                TEXT_VIEW_SET_TEXT_SIZE_DEPTH.remove()
            } else {
                TEXT_VIEW_SET_TEXT_SIZE_DEPTH.set(depth)
            }
        }
    }

    internal fun isPaintSizeOwnedByTextLayout(trace: Array<out StackTraceElement?>?): Boolean {
        if (trace == null) {
            return false
        }
        var fromSpan = false
        var fromTextLayout = false
        for (element in trace) {
            if (element == null) {
                continue
            }
            val className = element.className ?: continue
            if (className.startsWith("android.text.style.")) {
                fromSpan = true
            }
            if (className.startsWith("android.text.MeasuredParagraph")
                || className.startsWith("android.text.StaticLayout")
                || className.startsWith("android.text.TextLine")
            ) {
                fromTextLayout = true
            }
        }
        return fromSpan && fromTextLayout
    }

    @JvmStatic
    fun shouldForceTextUnitForTest(
        unit: Int,
        domainPlan: FontDomainPlan?
    ): Boolean {
        return TextSizePolicy.shouldForceTextUnit(unit, domainPlan)
    }

    internal fun routeNameForTextViewSetTextSize(unit: Int): String {
        return if (unit == TypedValue.COMPLEX_UNIT_SP)
            "textview_sp_rewrite"
        else
            "textview_absolute_rewrite"
    }

    // This route compares against Android's actual emulated framework metric field.
    @Suppress("DEPRECATION")
    internal fun isSpAlreadyCoveredByScaledDensity(
        textView: TextView?,
        factor: Float,
    ): Boolean {
        val metrics = textView?.resources?.displayMetrics ?: return false
        return FieldRewriteMath.isSpAlreadyCoveredByScaledDensity(
            metrics.density,
            metrics.scaledDensity,
            factor,
        )
    }

    /**
     * Variant for callers that already hold a `DisplayMetrics` instance.
     *
     * `TextView.resources.displayMetrics` re-enters the DPIS
     * `Resources.getDisplayMetrics` hook, so re-reading it inside this helper
     * would double the metrics work of every `TextView.setTextSize` call.
     */
    @Suppress("DEPRECATION")
    internal fun isSpAlreadyCoveredByScaledDensity(
        metrics: DisplayMetrics?,
        factor: Float,
    ): Boolean {
        if (metrics == null) {
            return false
        }
        return FieldRewriteMath.isSpAlreadyCoveredByScaledDensity(
            metrics.density,
            metrics.scaledDensity,
            factor,
        )
    }

    private fun isVerboseFontLogsEnabled(store: DpisConfigStore?): Boolean {
        return store != null && store.isFontDebugOverlayEnabled
    }

}
