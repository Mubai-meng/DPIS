package io.github.kwensiu.dpis.fonts.diagnostics

import io.github.kwensiu.dpis.fonts.runtime.FieldRewriteMath
import java.util.Collections
import java.util.WeakHashMap

object ProvenanceTracker {
    private const val MAX_SLOTS = 4
    private const val FACTOR_MATCH_TOLERANCE = 0.001f
    private val entries = Collections.synchronizedMap(WeakHashMap<Any, Entry>())

    /**
     * Reusable result carrier for [resolve]. One instance per thread keeps the
     * hot path allocation-free; callers must read it before the next call.
     */
    class Resolution {
        @JvmField
        var alreadyApplied = false
        @JvmField
        var targetPx = 0f
    }

    private val RESOLUTION: ThreadLocal<Resolution> = ThreadLocal.withInitial { Resolution() }

    /**
     * Single-pass resolution for the `Paint.setTextSize` hot path.
     *
     * The three historical entry points ([invalidateIfDrifted], [isKnownApplied],
     * [resolveScaled]) each took the `entries` monitor and the entry monitor, so
     * one `Paint.setTextSize` invocation paid three `WeakHashMap` lookups and
     * three monitor acquisitions. `Paint.setTextSize` is called more than 100k
     * times per capture in scroll-heavy apps, so this collapses the work into one
     * lookup plus one monitor while preserving the exact same ordering of the
     * three steps (drift invalidation, applied check, scaled resolution).
     */
    @JvmStatic
    fun resolve(
        paint: Any?,
        currentPx: Float,
        incomingPx: Float,
        factor: Float,
    ): Resolution {
        val out = RESOLUTION.get()!!
        out.alreadyApplied = false
        out.targetPx = incomingPx
        if (paint == null) {
            return out
        }
        val scalable = incomingPx > 0f && isScaleFactorActive(factor)
        // Collections.synchronizedMap already guards this single read.
        val found = entries[paint]
        if (found == null && !scalable) {
            return out
        }
        val entry = found ?: getOrCreateEntry(paint)
        synchronized(entry) {
            entry.invalidateIfDrifted(currentPx)
            val knownApplied = entry.isKnownAppliedLocked(incomingPx, factor)
            // A value produced by a stronger domain with another per-domain scale must be
            // kept as-is; rescaling it would compound two different domain factors.
            val appliedAtOtherFactor = !knownApplied &&
                entry.isAppliedAtOtherFactorLocked(incomingPx, factor)
            out.alreadyApplied = knownApplied || appliedAtOtherFactor
            // resolveScaled() never touched the entry for a non-positive or
            // inactive-factor input, so keep that guard to avoid rebasing the
            // base size on a 0f write.
            if (scalable && !out.alreadyApplied) {
                out.targetPx = entry.resolveScaledLocked(incomingPx, factor)
            }
        }
        return out
    }

    @JvmStatic
    fun isKnownApplied(paint: Any?, incomingPx: Float, factor: Float): Boolean {
        val entry = getEntry(paint) ?: return false
        synchronized(entry) { return entry.isKnownAppliedLocked(incomingPx, factor) }
    }

    @JvmStatic
    fun resolveScaled(paint: Any?, incomingPx: Float, factor: Float): Float {
        if (paint == null || incomingPx <= 0f || !isScaleFactorActive(factor)) return incomingPx
        val entry = getOrCreateEntry(paint); synchronized(entry) {
            return entry.resolveScaledLocked(
                incomingPx,
                factor
            )
        }
    }

    @JvmStatic
    fun recordApplied(paint: Any?, appliedPx: Float, factor: Float) {
        if (paint == null || appliedPx <= 0f || !isScaleFactorActive(factor)) return
        val entry = getOrCreateEntry(paint); synchronized(entry) {
            if (entry.basePxBySlot[0] <= 0f) entry.basePxBySlot[0] =
                appliedPx / factor; entry.lastAppliedPxBySlot[0] =
            appliedPx; entry.factorAtApplyBySlot[0] = factor; entry.syncPrimaryFields()
        }
    }

    @JvmStatic
    fun invalidateIfDrifted(paint: Any?, currentPx: Float) {
        getEntry(paint)?.let { synchronized(it) { it.invalidateIfDrifted(currentPx) } }
    }

    @JvmStatic
    fun snapshotForTest(paint: Any?): Entry? =
        getEntry(paint)?.let { synchronized(it) { Entry(it) } }

    // `entries` is a Collections.synchronizedMap, so each individual get/put is
    // already guarded; the extra monitor below only makes get+put atomic.
    private fun getEntry(paint: Any?): Entry? = if (paint == null) null else entries[paint]
    private fun getOrCreateEntry(paint: Any): Entry =
        synchronized(entries) { entries[paint] ?: Entry().also { entries[paint] = it } }

    private fun isScaleFactorActive(factor: Float) = factor > 0f && factor != 1f

    class Entry {
        @JvmField
        var basePx = 0f
        @JvmField
        var lastAppliedPx: Float? = null
        @JvmField
        var factorAtApply: Float? = null
        @JvmField
        val basePxBySlot: FloatArray
        @JvmField
        val lastAppliedPxBySlot: Array<Float?>
        @JvmField
        val factorAtApplyBySlot: Array<Float?>

        constructor() : this(
            FloatArray(MAX_SLOTS),
            arrayOfNulls(MAX_SLOTS),
            arrayOfNulls(MAX_SLOTS)
        )

        internal constructor(source: Entry) : this(
            source.basePxBySlot.clone(),
            source.lastAppliedPxBySlot.clone(),
            source.factorAtApplyBySlot.clone()
        )

        private constructor(base: FloatArray, applied: Array<Float?>, factors: Array<Float?>) {
            basePxBySlot = base; lastAppliedPxBySlot = applied; factorAtApplyBySlot =
                factors; syncPrimaryFields()
        }

        private fun findBaseSlot(px: Float) = (0 until MAX_SLOTS).firstOrNull {
            basePxBySlot[it] > 0f && FieldRewriteMath.approximatelyEqual(
                px,
                basePxBySlot[it]
            )
        } ?: -1

        private fun findReusableSlot() =
            (0 until MAX_SLOTS).firstOrNull { basePxBySlot[it] <= 0f } ?: MAX_SLOTS - 1

        private fun matchesKnownScaledSize(slot: Int, px: Float, factor: Float) =
            basePxBySlot[slot] > 0f && FieldRewriteMath.approximatelyEqual(
                px,
                basePxBySlot[slot] * factor
            )

        internal fun isAppliedAtOtherFactorLocked(px: Float, factor: Float): Boolean {
            repeat(MAX_SLOTS) { slot ->
                val applied = lastAppliedPxBySlot[slot]
                val appliedFactor = factorAtApplyBySlot[slot]
                if (applied != null && applied > 0f && appliedFactor != null &&
                    kotlin.math.abs(appliedFactor - factor) > FACTOR_MATCH_TOLERANCE &&
                    FieldRewriteMath.approximatelyEqual(px, applied)
                ) {
                    return true
                }
            }
            return false
        }

        internal fun isKnownAppliedLocked(px: Float, factor: Float): Boolean {
            repeat(MAX_SLOTS) { slot ->
                if (FieldRewriteMath.isKnownAppliedPaintSize(
                        px,
                        factor,
                        lastAppliedPxBySlot[slot],
                        factorAtApplyBySlot[slot]
                    )
                ) {
                    promoteSlot(slot); return true
                }
            }; return false
        }

        fun resolveScaledLocked(px: Float, factor: Float): Float {
            if (isKnownAppliedLocked(
                    px,
                    factor
                )
            ) return px; repeat(MAX_SLOTS) { slot ->
                if (matchesKnownScaledSize(slot, px, factor)) {
                    promoteSlot(slot); return px
                }
            }
            var slot = findBaseSlot(px); if (slot < 0) {
                slot = findReusableSlot(); basePxBySlot[slot] = px; lastAppliedPxBySlot[slot] =
                    null; factorAtApplyBySlot[slot] = null
            }; promoteSlot(slot); return basePxBySlot[0] * factor
        }

        fun invalidateIfDrifted(currentPx: Float) {
            repeat(MAX_SLOTS) { slot ->
                val applied =
                    lastAppliedPxBySlot[slot]; if (applied != null && applied > 0f && !FieldRewriteMath.approximatelyEqual(
                    currentPx,
                    applied
                )
            ) {
                lastAppliedPxBySlot[slot] = null; factorAtApplyBySlot[slot] = null
            }
            }; syncPrimaryFields()
        }

        fun promoteSlot(slot: Int) {
            if (slot <= 0) {
                syncPrimaryFields(); return
            }
            val base = basePxBySlot[slot]
            val applied = lastAppliedPxBySlot[slot]
            val factor = factorAtApplyBySlot[slot]; for (i in slot downTo 1) {
                basePxBySlot[i] = basePxBySlot[i - 1]; lastAppliedPxBySlot[i] =
                    lastAppliedPxBySlot[i - 1]; factorAtApplyBySlot[i] = factorAtApplyBySlot[i - 1]
            }; basePxBySlot[0] = base; lastAppliedPxBySlot[0] = applied; factorAtApplyBySlot[0] =
                factor; syncPrimaryFields()
        }

        fun syncPrimaryFields() {
            basePx = basePxBySlot[0]; lastAppliedPx = lastAppliedPxBySlot[0]; factorAtApply =
                factorAtApplyBySlot[0]
        }
    }
}
