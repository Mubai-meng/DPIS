package com.dpis.module.runtime.font

import android.graphics.Paint
import android.text.TextPaint
import com.dpis.module.diagnostics.DpisLog
import com.dpis.module.diagnostics.RuntimeHotPathEvents
import com.dpis.module.fonts.diagnostics.DebugStatsReporter
import com.dpis.module.fonts.runtime.MutationScheduler
import com.dpis.module.fonts.diagnostics.ProvenanceTracker
import com.dpis.module.runtime.hooks.HookBackend
import com.dpis.module.runtime.hooks.HookBackend.HookBuilder
import com.dpis.module.runtime.hooks.HookBackend.Hooker
import com.dpis.module.runtime.hooks.HookCapabilities
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger

internal object PaintTextSizeHookInstaller {
    private const val HOT_LOG_INTERVAL = 32
    private const val HOOK_ID_PAINT_SET_TEXT_SIZE = "paint_set_text_size"
    private const val HOOK_ID_TEXTPAINT_SET_TEXT_SIZE = "textpaint_set_text_size"

    /**
     * Upper bound on how many times per process the `Paint.setTextSize` hook is
     * allowed to capture a Java stack trace purely to detect span/layout owned
     * writes. Capturing the stack costs more than the rest of the hook combined
     * and, across three real capture packs (51,401 APPLY decisions), never
     * changed the decision. See [installPaintTextSizeHook].
     */
    private val LAYOUT_PROBE_BUDGET = AtomicInteger(512)

    @Throws(ReflectiveOperationException::class)
    fun installPaintTextSizeHooks(
        xposed: HookBackend,
        factor: Float,
        targetPercent: Int?,
        packageName: String?,
        apiCapabilities: HookCapabilities
    ) {
        val paintSetTextSize = Paint::class.java.getDeclaredMethod(
            "setTextSize", Float::class.javaPrimitiveType
        )
        installPaintTextSizeHook(
            xposed, paintSetTextSize, HOOK_ID_PAINT_SET_TEXT_SIZE, "paint_text_size_fallback",
            "paint-size", "Paint.setTextSize fallback applied", "Paint.setTextSize override",
            factor, targetPercent, packageName, apiCapabilities
        )
        try {
            val textPaintSetTextSize =
                TextPaint::class.java.getMethod("setTextSize", Float::class.javaPrimitiveType)
            if (textPaintSetTextSize == paintSetTextSize) {
                return
            }
            installPaintTextSizeHook(
                xposed, textPaintSetTextSize, HOOK_ID_TEXTPAINT_SET_TEXT_SIZE,
                "textpaint_text_size_fallback", "textpaint-size",
                "TextPaint.setTextSize fallback applied", "TextPaint.setTextSize override",
                factor, targetPercent, packageName, apiCapabilities
            )
        } catch (t: Throwable) {
            ForceTextSizeDiagnostics.logIfChanged(
                ForceTextSizeDiagnostics.buildFontLogKey(packageName, "textpaint-hook-skip"),
                "DPIS_FONT TextPaint.setTextSize hook skipped: "
                        + t.javaClass.getSimpleName()
            )
        }
    }

    private fun installPaintTextSizeHook(
        xposed: HookBackend,
        method: Method,
        hookId: String,
        eventName: String,
        sampleName: String,
        appliedMessage: String,
        overrideLabel: String,
        factor: Float,
        targetPercent: Int?,
        packageName: String?,
        apiCapabilities: HookCapabilities
    ) {
        apiCapabilities.applyStableHookId<HookBuilder>(
            xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE), hookId
        ).intercept(Hooker { chain: HookBackend.Chain ->
                    if (true == ForceTextSizeHookRuntime.INTERNAL_UPDATE.get()) {
                        return@Hooker chain.proceed()
                    }
                    if (!TextSizePolicy.isTargetPercentActive(targetPercent)) {
                        return@Hooker chain.proceed()
                    }
                    val thisObject = chain.thisObject
                    if (thisObject !is Paint) {
                        return@Hooker chain.proceed()
                    }
                    val incoming = chain.getArg(0) as Float
                    val currentPx = thisObject.textSize
                    val transactionTarget = MutationScheduler.currentTransactionTarget()
                    // One map lookup and one entry monitor for all three
                    // provenance steps (drift invalidation, applied check,
                    // scaled resolution).
                    val resolution = ProvenanceTracker.resolve(
                        thisObject, currentPx, incoming, factor
                    )
                    val targetPx = resolution.targetPx
                    val strongerDomainOwns = ForceTextSizeHookRuntime.isInsideTextViewSetTextSize
                    var decision = MutationScheduler.decide(
                        incoming, currentPx, targetPx, factor, strongerDomainOwns,
                        transactionTarget, resolution.alreadyApplied
                    )
                    val captureOpen = RuntimeHotPathEvents.isCaptureOpen()
                    var detailSuffix = ""
                    if (decision.action() == MutationScheduler.Action.APPLY) {
                        // Walking the Java stack is by far the most expensive step
                        // on this path (full frame array copy plus symbolication).
                        // Measured over 51,401 APPLY decisions in a Telegram client
                        // it never once reported "owned by text layout", because
                        // span/layout driven Paint.setTextSize calls are already
                        // absorbed by the provenance table above. Probe a bounded
                        // number of times per process instead of on every mutation,
                        // and always probe while a capture is open so the evidence
                        // stays available.
                        if (captureOpen || LAYOUT_PROBE_BUDGET.get() > 0) {
                            val trace = Thread.currentThread().stackTrace
                            if (ForceTextSizeHookRuntime.isPaintSizeOwnedByTextLayout(trace)) {
                                decision = MutationScheduler.decide(
                                    incoming, currentPx, targetPx, factor, true,
                                    transactionTarget, resolution.alreadyApplied
                                )
                                if (captureOpen) {
                                    detailSuffix =
                                        ForceTextSizeDiagnostics.summarizePaintFallbackStack(trace)
                                }
                            }
                            if (!captureOpen) {
                                LAYOUT_PROBE_BUDGET.decrementAndGet()
                            }
                        }
                    }
                    if (decision.action() != MutationScheduler.Action.APPLY) {
                        if (decision.action() == MutationScheduler.Action.KEEP_CURRENT) {
                            if (captureOpen) {
                                RuntimeHotPathEvents.kept(
                                    packageName,
                                    eventName,
                                    ("reason=current_target, paint="
                                            + thisObject.javaClass.name
                                            + ", factor=" + factor
                                            + ", percent=" + targetPercent)
                                )
                            }
                            return@Hooker null
                        }
                        if (decision.action() == MutationScheduler.Action.PASS_THROUGH) {
                            ProvenanceTracker.recordApplied(thisObject, incoming, factor)
                            if (captureOpen) {
                                RuntimeHotPathEvents.kept(
                                    packageName,
                                    eventName,
                                    "reason=transaction_target, paint=" + thisObject.javaClass.name
                                )
                            }
                        }
                        return@Hooker chain.proceed()
                    }
                    // The detail description is only consumed by diagnostics
                    // sinks, which are all no-ops while no capture is running.
                    val detail = if (captureOpen) {
                        ("paint=" + thisObject.javaClass.name
                                + ", in=" + incoming
                                + ", out=" + decision.targetPx()
                                + ", factor=" + factor
                                + ", percent=" + targetPercent
                                + detailSuffix)
                    } else {
                        null
                    }
                    RuntimeHotPathEvents.begin(
                        packageName,
                        eventName,
                        detail
                    )
                    var result: Any?
                    try {
                        result = MutationScheduler.withMutation(decision.targetPx(), factor) {
                            chain.proceed(arrayOf<Any?>(decision.targetPx()))
                        }
                        ProvenanceTracker.recordApplied(
                            thisObject,
                            decision.targetPx(),
                            factor
                        )
                        RuntimeHotPathEvents.applied(
                            packageName,
                            eventName,
                            detail
                        )
                        ForceTextSizeDiagnostics.bridgeMutationAppliedIfChanged(
                            xposed,
                            packageName,
                            hookId,
                            appliedMessage
                        )
                    } finally {
                        RuntimeHotPathEvents.end(
                            packageName,
                            eventName,
                            detail
                        )
                    }
            if (ForceTextSizeDiagnostics.verboseFontLogsEnabled && DpisLog.isLoggingEnabled()) {
                ForceTextSizeDiagnostics.logSampled(
                    ForceTextSizeDiagnostics.buildHotFontLogKey(packageName, sampleName),
                            ("DPIS_FONT " + overrideLabel + ": in=" + incoming
                                    + ", out=" + decision.targetPx()
                                    + ", factor=" + factor
                                    + ", percent=" + targetPercent),
                            HOT_LOG_INTERVAL
                        )
                ForceTextSizeDiagnostics.logCallerSample(packageName, sampleName)
                    }
                    DebugStatsReporter.record(
                        sampleName,
                        thisObject.javaClass.getName(),
                        null
                    )
                    result
                })
    }

    @JvmStatic
    internal fun resolvePaintFallbackDecisionForTest(
        paint: Any?,
        incomingPx: Float,
        currentPx: Float,
        factor: Float,
        strongerDomainOwns: Boolean
    ): MutationScheduler.Decision {
        val targetPx = ProvenanceTracker.resolveScaled(paint, incomingPx, factor)
        return MutationScheduler.decide(
            incomingPx,
            currentPx,
            targetPx,
            factor,
            strongerDomainOwns,
            null,
            ProvenanceTracker.isKnownApplied(paint, incomingPx, factor)
        )
    }
}
