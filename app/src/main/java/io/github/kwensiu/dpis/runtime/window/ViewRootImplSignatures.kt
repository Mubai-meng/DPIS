package io.github.kwensiu.dpis.runtime.window

import android.graphics.Rect
import java.lang.reflect.Method

/**
 * Signature-tolerant lookup for hidden `android.view.ViewRootImpl` members.
 *
 * The exact signatures drift between AOSP releases and vendor frameworks:
 *
 * - AOSP up to Android 13: `performTraversals()V`, `setFrame(Rect, boolean)V`
 * - Android 17 (verified on OnePlus `PLK110` / ColorOS 17): `performTraversals(J)V`,
 *   `setFrame(Rect)V`
 *
 * Hard-coding either shape throws `NoSuchMethodException` on the other, which aborts the
 * whole probe installation. Every lookup here returns `null` instead of throwing so callers
 * can degrade per hook.
 */
object ViewRootImplSignatures {
    private const val PERFORM_TRAVERSALS = "performTraversals"
    private const val PERFORM_MEASURE = "performMeasure"
    private const val SET_FRAME = "setFrame"

    /** Resolves `performTraversals`, preferring the Android 17 `(long)` overload. */
    @JvmStatic
    fun resolvePerformTraversals(viewRootImplClass: Class<*>): Method? =
        viewRootImplClass.declaredMethods
            .filter { it.name == PERFORM_TRAVERSALS }
            .minByOrNull(::performTraversalsRank)

    /** Resolves `performMeasure(int, int)`, falling back to any same-named overload. */
    @JvmStatic
    fun resolvePerformMeasure(viewRootImplClass: Class<*>): Method? {
        val twoInts = viewRootImplClass.declaredMethods.firstOrNull { method ->
            method.name == PERFORM_MEASURE &&
                method.parameterTypes.size == 2 &&
                method.parameterTypes[0] == Integer.TYPE &&
                method.parameterTypes[1] == Integer.TYPE
        }
        return twoInts ?: viewRootImplClass.declaredMethods.firstOrNull {
            it.name == PERFORM_MEASURE
        }
    }

    /**
     * Resolves `setFrame`, preferring the Android 17 single-argument `(Rect)` overload and
     * falling back to the older `(Rect, boolean)` shape.
     */
    @JvmStatic
    fun resolveSetFrame(viewRootImplClass: Class<*>): Method? {
        val rectOnly = viewRootImplClass.declaredMethods.firstOrNull { method ->
            method.name == SET_FRAME &&
                method.parameterTypes.size == 1 &&
                method.parameterTypes[0] == Rect::class.java
        }
        if (rectOnly != null) return rectOnly
        return viewRootImplClass.declaredMethods.firstOrNull { method ->
            method.name == SET_FRAME &&
                method.parameterTypes.size == 2 &&
                method.parameterTypes[0] == Rect::class.java &&
                method.parameterTypes[1] == java.lang.Boolean.TYPE
        }
    }

    /**
     * True when the resolved `setFrame` still carries the `withinRelayout` boolean that
     * Android 17 dropped. Hookers use this instead of assuming an argument count.
     */
    @JvmStatic
    fun setFrameCarriesWithinRelayout(method: Method): Boolean {
        val parameterTypes = method.parameterTypes
        return parameterTypes.size >= 2 && parameterTypes[1] == java.lang.Boolean.TYPE
    }

    /** Lower rank wins: Android 17 `(long)` first, then legacy no-arg, then anything else. */
    private fun performTraversalsRank(method: Method): Int {
        val parameterTypes = method.parameterTypes
        return when {
            parameterTypes.size == 1 && parameterTypes[0] == java.lang.Long.TYPE -> 0
            parameterTypes.isEmpty() -> 1
            else -> 2
        }
    }
}
