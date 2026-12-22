package io.github.kwensiu.dpis.runtime.font

/**
 * Sampling rule for the `Paint.setTextSize` layout-ownership stack probe.
 *
 * The probe walks the caller's Java stack to decide whether a write is owned by
 * text layout. It is by far the most expensive step of the hook, so it must not
 * run per mutation:
 *
 * - Without a capture it is bounded per process by
 *   `PaintTextSizeHookInstaller.LAYOUT_PROBE_BUDGET`.
 * - With a capture it used to run on every APPLY decision, which put one full
 *   stack symbolication per mutation on the UI thread while the exported
 *   latency percentiles (measured after the walk) stayed flat.
 *
 * While a capture is open the probe is sampled instead: one APPLY decision out
 * of [CAPTURE_PROBE_STRIDE]. The historical owned-by-layout hit rate over three
 * real capture packs is zero, so sparse sampling cannot hide a real owner, and
 * a stride of 64 still covers a long scroll with hundreds of probes.
 */
internal object LayoutProbeSchedule {
    /** One probe per this many APPLY decisions while a capture is open. */
    const val CAPTURE_PROBE_STRIDE = 64

    /**
     * @param decisionIndex zero-based APPLY-decision counter for the current
     *   capture; ignored when [captureOpen] is false.
     */
    fun shouldProbe(decisionIndex: Int, captureOpen: Boolean): Boolean =
        !captureOpen || decisionIndex % CAPTURE_PROBE_STRIDE == 0
}
