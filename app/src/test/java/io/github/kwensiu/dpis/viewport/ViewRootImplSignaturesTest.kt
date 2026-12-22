package io.github.kwensiu.dpis.viewport

import android.graphics.Rect
import io.github.kwensiu.dpis.runtime.window.ViewRootImplSignatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the signature-tolerant resolution that keeps the ViewRoot probes installing across the
 * Android 13 -> Android 17 signature change observed on OnePlus `PLK110` / ColorOS 17:
 * `performTraversals()V` became `performTraversals(J)V` and `setFrame(Rect, boolean)V` became
 * `setFrame(Rect)V`.
 */
class ViewRootImplSignaturesTest {
    @Test
    fun android17ShapesAreResolved() {
        val clazz = Android17ViewRoot::class.java

        val performTraversals = ViewRootImplSignatures.resolvePerformTraversals(clazz)
        assertNotNull(performTraversals)
        assertEquals(1, performTraversals!!.parameterTypes.size)
        assertEquals(java.lang.Long.TYPE, performTraversals.parameterTypes[0])

        val performMeasure = ViewRootImplSignatures.resolvePerformMeasure(clazz)
        assertNotNull(performMeasure)
        assertEquals(2, performMeasure!!.parameterTypes.size)

        val setFrame = ViewRootImplSignatures.resolveSetFrame(clazz)
        assertNotNull(setFrame)
        assertEquals(1, setFrame!!.parameterTypes.size)
        assertEquals(Rect::class.java, setFrame.parameterTypes[0])
        assertFalse(ViewRootImplSignatures.setFrameCarriesWithinRelayout(setFrame))
    }

    @Test
    fun legacyShapesAreStillResolved() {
        val clazz = LegacyViewRoot::class.java

        val performTraversals = ViewRootImplSignatures.resolvePerformTraversals(clazz)
        assertNotNull(performTraversals)
        assertEquals(0, performTraversals!!.parameterTypes.size)

        val setFrame = ViewRootImplSignatures.resolveSetFrame(clazz)
        assertNotNull(setFrame)
        assertEquals(2, setFrame!!.parameterTypes.size)
        assertTrue(ViewRootImplSignatures.setFrameCarriesWithinRelayout(setFrame))
    }

    @Test
    fun android17ShapeWinsWhenBothOverloadsCoexist() {
        val clazz = BothShapesViewRoot::class.java

        val performTraversals = ViewRootImplSignatures.resolvePerformTraversals(clazz)

        assertNotNull(performTraversals)
        assertEquals(java.lang.Long.TYPE, performTraversals!!.parameterTypes[0])
        // setFrame(Rect) is preferred over setFrame(Rect, boolean).
        val setFrame = ViewRootImplSignatures.resolveSetFrame(clazz)
        assertNotNull(setFrame)
        assertEquals(1, setFrame!!.parameterTypes.size)
    }

    @Test
    fun missingMembersResolveToNullInsteadOfThrowing() {
        val clazz = EmptyViewRoot::class.java

        assertNull(ViewRootImplSignatures.resolvePerformTraversals(clazz))
        assertNull(ViewRootImplSignatures.resolvePerformMeasure(clazz))
        assertNull(ViewRootImplSignatures.resolveSetFrame(clazz))
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class Android17ViewRoot {
        fun performTraversals(hasWindowFocus: Long) = Unit

        fun performMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = Unit

        fun setFrame(frame: Rect) = Unit
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class LegacyViewRoot {
        fun performTraversals() = Unit

        fun setFrame(frame: Rect, withinRelayout: Boolean) = Unit
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class BothShapesViewRoot {
        fun performTraversals() = Unit

        fun performTraversals(hasWindowFocus: Long) = Unit

        fun setFrame(frame: Rect) = Unit

        fun setFrame(frame: Rect, withinRelayout: Boolean) = Unit
    }

    private class EmptyViewRoot {
        fun unrelated() = Unit
    }
}
