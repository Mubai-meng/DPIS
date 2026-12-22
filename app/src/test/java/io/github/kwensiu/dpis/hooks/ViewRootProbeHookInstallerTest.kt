package io.github.kwensiu.dpis.hooks

import io.github.kwensiu.dpis.runtime.window.ViewRootProbeHookInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ViewRootProbeHookInstallerTest {
    @Test
    fun buildsViewLogWithMeasuredSize() {
        val message = ViewRootProbeHookInstaller.buildViewLog(900, 1840)

        assertEquals("ViewRoot probe(rootView): width=900, height=1840", message)
    }

    @Test
    fun buildsMeasureLogWithExactSpecs() {
        val widthSpec = (0x1 shl 30) or 900
        val heightSpec = (0x1 shl 30) or 1840

        val message = ViewRootProbeHookInstaller.buildMeasureLog(widthSpec, heightSpec)

        assertEquals(
            "ViewRoot probe(performMeasure): widthSpec=EXACTLY(900), heightSpec=EXACTLY(1840)",
            message,
        )
    }

    @Test
    fun buildsSetFrameLogWithFrameSizes() {
        val message = ViewRootProbeHookInstaller.buildSetFrameLog(1080, 2376, 900, 1840, true)

        assertEquals(
            "ViewRoot probe(setFrame): withinRelayout=true, frame=900x1840, oldWinFrame=1080x2376",
            message,
        )
    }

    @Test
    fun buildsSetFrameLogWithoutRelayoutFlagForCurrentFrameworkSignature() {
        val message = ViewRootProbeHookInstaller.buildSetFrameLog(1080, 2376, 900, 1840, null)

        assertEquals(
            "ViewRoot probe(setFrame): withinRelayout=unknown, frame=900x1840, oldWinFrame=1080x2376",
            message,
        )
    }

    @Test
    fun buildsRelayoutWindowAfterLog() {
        val message = ViewRootProbeHookInstaller.buildRelayoutWindowLog(
            "after",
            0,
            1080,
            2376,
            1080,
            2376,
            0,
            0,
        )

        assertEquals(
            "ViewRoot probe(relayoutWindow:after): result=0, relayoutFrame=1080x2376, tmpFrame=1080x2376, winFrame=0x0",
            message,
        )
    }

    @Test
    fun buildsHandleResizedLog() {
        val message = ViewRootProbeHookInstaller.buildHandleResizedLog(1080, 2376)

        assertEquals("ViewRoot probe(handleResized): frame=1080x2376", message)
    }

    @Test
    fun overridesOnlyWhenSetFrameMatchesTopLevelRelayoutFrame() {
        val shouldOverride = ViewRootProbeHookInstaller.shouldOverrideSetFrame(
            1080,
            2376,
            1080,
            2376,
            600,
            1227,
        )

        assertEquals(false, shouldOverride)
    }

    @Test
    fun doesNotOverrideChildWindowFrame() {
        val shouldOverride = ViewRootProbeHookInstaller.shouldOverrideSetFrame(
            1080,
            2376,
            561,
            231,
            600,
            1227,
        )

        assertEquals(false, shouldOverride)
    }

    /**
     * The frame override is a functional hook. It used to sit inside the
     * `FRAME_LOG_COUNT` budget, so after the eighth frame the viewport override
     * silently stopped being applied for the rest of the process lifetime while
     * logging kept working.
     */
    @Test
    fun appliesFrameOverrideOutsideTheLogBudget() {
        val source = File(
            "src/main/java/io/github/kwensiu/dpis/runtime/window/ViewRootProbeHookInstaller.kt"
        ).readText()
        val applyIndex = source.indexOf("maybeOverrideSetFrame(active.thisObject, frame)")
        val budgetIndex = source.indexOf("FRAME_LOG_COUNT.incrementAndGet() <= MAX_LOGS")

        assertTrue("frame override call must exist", applyIndex >= 0)
        assertTrue("frame log budget must exist", budgetIndex >= 0)
        assertTrue(
            "maybeOverrideSetFrame must run before the log budget is consulted",
            applyIndex < budgetIndex,
        )
    }
}
