package io.github.kwensiu.dpis.runtime.font

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutProbeScheduleTest {
    @Test
    fun probesEveryDecisionWithoutCapture() {
        // Without a capture the per-process budget, not the index, decides.
        for (index in 0..200) {
            assertTrue(LayoutProbeSchedule.shouldProbe(index, captureOpen = false))
        }
    }

    @Test
    fun samplesOneDecisionPerStrideDuringCapture() {
        val stride = LayoutProbeSchedule.CAPTURE_PROBE_STRIDE

        assertTrue(LayoutProbeSchedule.shouldProbe(0, captureOpen = true))
        assertTrue(LayoutProbeSchedule.shouldProbe(stride, captureOpen = true))
        assertTrue(LayoutProbeSchedule.shouldProbe(stride * 2, captureOpen = true))

        assertFalse(LayoutProbeSchedule.shouldProbe(1, captureOpen = true))
        assertFalse(LayoutProbeSchedule.shouldProbe(stride - 1, captureOpen = true))
        assertFalse(LayoutProbeSchedule.shouldProbe(stride + 1, captureOpen = true))
    }

    @Test
    fun captureProbeCountStaysWithinOnePerStrideWindow() {
        val stride = LayoutProbeSchedule.CAPTURE_PROBE_STRIDE
        val decisions = stride * 40

        val probes = (0 until decisions).count {
            LayoutProbeSchedule.shouldProbe(it, captureOpen = true)
        }

        assertEquals(40, probes)
    }
}
