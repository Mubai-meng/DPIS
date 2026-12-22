package io.github.kwensiu.dpis.fonts.diagnostics

import io.github.kwensiu.dpis.fonts.runtime.MutationScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProvenanceTrackerTest {
    @Test
    fun recordsBaseAndLastAppliedForPaintLikeObject() {
        val paint = Any()
        val adjusted = ProvenanceTracker.resolveScaled(paint, 18f, 2.0f)
        ProvenanceTracker.recordApplied(paint, adjusted, 2.0f)

        val entry = checkNotNull(ProvenanceTracker.snapshotForTest(paint))
        assertEquals(18f, entry.basePx, 0.0001f)
        assertEquals(36f, checkNotNull(entry.lastAppliedPx), 0.0001f)
        assertEquals(2.0f, checkNotNull(entry.factorAtApply), 0.0001f)
        assertTrue(ProvenanceTracker.isKnownApplied(paint, 36f, 2.0f))
    }

    @Test
    fun unknownPaintWriteScalesWithoutTextViewProvenance() {
        val paint = Any()
        val adjusted = ProvenanceTracker.resolveScaled(paint, 18f, 2.0f)

        val entry = checkNotNull(ProvenanceTracker.snapshotForTest(paint))
        assertEquals(36f, adjusted, 0.0001f)
        assertEquals(18f, entry.basePx, 0.0001f)
        assertFalse(ProvenanceTracker.isKnownApplied(paint, 36f, 2.0f))
    }

    @Test
    fun invalidatesKnownAppliedWhenFactorChanges() {
        val paint = Any()
        val adjusted = ProvenanceTracker.resolveScaled(paint, 18f, 2.0f)
        ProvenanceTracker.recordApplied(paint, adjusted, 2.0f)

        assertFalse(ProvenanceTracker.isKnownApplied(paint, 36f, 1.5f))
    }

    @Test
    fun invalidatesKnownAppliedWhenCurrentSizeDriftedExternally() {
        val paint = Any()
        val adjusted = ProvenanceTracker.resolveScaled(paint, 18f, 2.0f)
        ProvenanceTracker.recordApplied(paint, adjusted, 2.0f)
        ProvenanceTracker.invalidateIfDrifted(paint, 20f)

        val entry = checkNotNull(ProvenanceTracker.snapshotForTest(paint))
        assertNull(entry.lastAppliedPx)
        assertNull(entry.factorAtApply)
        assertFalse(ProvenanceTracker.isKnownApplied(paint, 36f, 2.0f))
    }

    @Test
    fun doesNotTrustBaseTimesFactorCoincidenceAsAppliedProof() {
        val paint = Any()
        ProvenanceTracker.resolveScaled(paint, 18f, 2.0f)

        assertFalse(ProvenanceTracker.isKnownApplied(paint, 36f, 2.0f))
    }

    @Test
    fun keepsCurrentPaintTargetWhenUpstreamRepeatsBaseSize() {
        val paint = Any()
        val adjusted = ProvenanceTracker.resolveScaled(paint, 18f, 0.93f)
        ProvenanceTracker.recordApplied(paint, adjusted, 0.93f)
        val decision = MutationScheduler.decide(18f, 16.74f, adjusted, 0.93f, false, null, false)

        assertEquals(MutationScheduler.Action.KEEP_CURRENT, decision.action())
    }

    @Test
    fun differentPaintDoesNotInheritAnotherPaintsAppliedTarget() {
        val textViewPaint = Any()
        val otherPaint = Any()
        ProvenanceTracker.recordApplied(textViewPaint, 28.2f, 0.94f)

        assertTrue(ProvenanceTracker.isKnownApplied(textViewPaint, 28.2f, 0.94f))
        assertFalse(ProvenanceTracker.isKnownApplied(otherPaint, 28.2f, 0.94f))
    }

    @Test
    fun driftedCurrentSizeClearsAppliedMark() {
        val paint = Any()
        ProvenanceTracker.recordApplied(paint, 28.2f, 0.94f)
        ProvenanceTracker.invalidateIfDrifted(paint, 30f)

        assertFalse(ProvenanceTracker.isKnownApplied(paint, 28.2f, 0.94f))
    }

    @Test
    fun scaledValueAfterDriftIsTreatedAsAlreadyScaledSafetyNet() {
        val paint = Any()
        val adjusted = ProvenanceTracker.resolveScaled(paint, 18f, 2.0f)
        ProvenanceTracker.recordApplied(paint, adjusted, 2.0f)
        ProvenanceTracker.invalidateIfDrifted(paint, 20f)

        val resolved = ProvenanceTracker.resolveScaled(paint, 36f, 2.0f)
        val entry = checkNotNull(ProvenanceTracker.snapshotForTest(paint))
        assertEquals(36f, resolved, 0.0001f)
        assertEquals(18f, entry.basePx, 0.0001f)
        assertNull(entry.lastAppliedPx)
        assertFalse(ProvenanceTracker.isKnownApplied(paint, 36f, 2.0f))
    }

    @Test
    fun reusedPaintKeepsMultipleBaseSizesFromAmplifyingEachOther() {
        val paint = Any()
        val firstAdjusted = ProvenanceTracker.resolveScaled(paint, 37f, 1.5f)
        ProvenanceTracker.recordApplied(paint, firstAdjusted, 1.5f)
        val secondAdjusted = ProvenanceTracker.resolveScaled(paint, 36f, 1.5f)
        ProvenanceTracker.recordApplied(paint, secondAdjusted, 1.5f)
        val firstAppliedAgain = ProvenanceTracker.resolveScaled(paint, 55.5f, 1.5f)

        assertEquals(55.5f, firstAdjusted, 0.0001f)
        assertEquals(54f, secondAdjusted, 0.0001f)
        assertEquals(55.5f, firstAppliedAgain, 0.0001f)
    }

    @Test
    fun doesNotTreatHigherOrderScaledSizeAsSafetyNet() {
        val paint = Any()
        val adjusted = ProvenanceTracker.resolveScaled(paint, 37f, 1.5f)
        ProvenanceTracker.recordApplied(paint, adjusted, 1.5f)
        val resolved = ProvenanceTracker.resolveScaled(paint, 83.25f, 1.5f)

        assertEquals(124.875f, resolved, 0.0001f)
    }

    @Test
    fun rebasesWhenIncomingSizeChanges() {
        val paint = Any()
        ProvenanceTracker.resolveScaled(paint, 18f, 2.0f)
        val adjusted = ProvenanceTracker.resolveScaled(paint, 22f, 2.0f)

        val entry = checkNotNull(ProvenanceTracker.snapshotForTest(paint))
        assertEquals(44f, adjusted, 0.0001f)
        assertEquals(22f, entry.basePx, 0.0001f)
    }

    @Test
    fun resolveMatchesTheSequentialProvenanceCalls() {
        // Sequential path: the three calls the hot path used to make.
        val sequential = Any()
        ProvenanceTracker.invalidateIfDrifted(sequential, 18f)
        val firstApplied = ProvenanceTracker.isKnownApplied(sequential, 18f, 2.0f)
        val firstTarget = ProvenanceTracker.resolveScaled(sequential, 18f, 2.0f)
        ProvenanceTracker.recordApplied(sequential, firstTarget, 2.0f)

        // Single-pass path.
        val single = Any()
        val first = ProvenanceTracker.resolve(single, 18f, 18f, 2.0f)
        ProvenanceTracker.recordApplied(single, first.targetPx, 2.0f)

        assertFalse(firstApplied)
        assertFalse(first.alreadyApplied)
        assertEquals(firstTarget, first.targetPx, 0.0001f)

        // Second visit, this time with the already-scaled size on the way in.
        ProvenanceTracker.invalidateIfDrifted(sequential, firstTarget)
        val secondApplied = ProvenanceTracker.isKnownApplied(sequential, firstTarget, 2.0f)
        val secondTarget = ProvenanceTracker.resolveScaled(sequential, firstTarget, 2.0f)

        val second = ProvenanceTracker.resolve(single, first.targetPx, first.targetPx, 2.0f)

        assertTrue(secondApplied)
        assertTrue(second.alreadyApplied)
        assertEquals(secondTarget, second.targetPx, 0.0001f)
    }

    @Test
    fun resolveDoesNotRebaseTheEntryOnANonPositiveIncomingSize() {
        val paint = Any()

        ProvenanceTracker.resolve(paint, 18f, 18f, 2.0f)
        val zero = ProvenanceTracker.resolve(paint, 18f, 0f, 2.0f)

        assertEquals(0f, zero.targetPx, 0.0001f)
        val entry = checkNotNull(ProvenanceTracker.snapshotForTest(paint))
        assertEquals(18f, entry.basePx, 0.0001f)
    }

    @Test
    fun resolveKeepsSizeAppliedAtAnotherFactorInsteadOfCompounding() {
        val paint = Any()
        ProvenanceTracker.recordApplied(paint, 36f, 2.0f)

        val repeatedApplied = ProvenanceTracker.resolve(paint, 36f, 36f, 1.5f)
        val repeatedAlreadyApplied = repeatedApplied.alreadyApplied
        val repeatedTargetPx = repeatedApplied.targetPx
        val baseResubmitted = ProvenanceTracker.resolve(paint, 36f, 18f, 1.5f)

        assertTrue(repeatedAlreadyApplied)
        assertEquals(36f, repeatedTargetPx, 0.0001f)
        assertFalse(baseResubmitted.alreadyApplied)
        assertEquals(27f, baseResubmitted.targetPx, 0.0001f)
    }

    @Test
    fun resolveLeavesAnUnknownPaintUntouchedWhenTheFactorIsInactive() {
        val paint = Any()

        val resolution = ProvenanceTracker.resolve(paint, 18f, 18f, 1.0f)

        assertFalse(resolution.alreadyApplied)
        assertEquals(18f, resolution.targetPx, 0.0001f)
        assertNull(ProvenanceTracker.snapshotForTest(paint))
    }
}
