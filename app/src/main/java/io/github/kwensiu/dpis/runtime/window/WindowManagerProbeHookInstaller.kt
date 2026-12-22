package io.github.kwensiu.dpis.runtime.window

import android.graphics.Rect
import io.github.kwensiu.dpis.diagnostics.DpisLog
import io.github.kwensiu.dpis.runtime.ProcessScopedInstallGate
import io.github.kwensiu.dpis.runtime.hooks.HookBackend
import io.github.kwensiu.dpis.runtime.probe.CallerTrace
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.Volatile

object WindowManagerProbeHookInstaller {
    /**
     * Hard budget for probe lines. `getCurrentWindowMetrics` and
     * `getMaximumWindowMetrics` are queried on every configuration change and
     * by every window-metrics consumer, and each line pays a full
     * [CallerTrace.capture] stack walk plus a reflective `getBounds()` call.
     * Twelve lines are enough to identify the call sites; everything past that
     * is pure overhead in the host app.
     */
    private const val MAX_LOGS = 12
    private val LOG_COUNT = AtomicInteger()

    @Volatile
    private var targetPackageName: String? = null
    @Volatile
    private var installedPid = -1
    @Volatile
    private var lastLog: String? = null

    @JvmStatic
    fun resetForHotReload() {
        installedPid = -1
        LOG_COUNT.set(0)
        lastLog = null
    }

    @JvmStatic
    @Throws(ReflectiveOperationException::class)
    fun install(xposed: HookBackend, packageName: String?) {
        if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) return
        synchronized(this) {
            if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) return
            targetPackageName = packageName
            val windowManagerClasses =
                resolveWindowManagerClasses(ClassLoader.getSystemClassLoader())
            // Mark the process before hooking anything. A per-method failure is
            // logged and skipped below, so a later install call must not re-run
            // the pass and stack a second hook on the methods that succeeded.
            installedPid = ProcessScopedInstallGate.currentPid()
            for (windowManagerClass in windowManagerClasses) {
                hookProbeMethod(xposed, windowManagerClass, "getCurrentWindowMetrics")
                hookProbeMethod(xposed, windowManagerClass, "getMaximumWindowMetrics")
            }
            DpisLog.i("WindowManager probe hook ready")
        }
    }

    /**
     * `android.view.WindowManager` is an interface: hooking its declarations is
     * unsupported and useless because the concrete `WindowManagerImpl` method
     * is what actually runs. Only concrete classes are returned.
     */
    @Throws(ReflectiveOperationException::class)
    @Suppress("PrivateApi")
    private fun resolveWindowManagerClasses(classLoader: ClassLoader): Set<Class<*>> {
        val classes = linkedSetOf(
            Class.forName("android.view.WindowManagerImpl", false, classLoader),
            Class.forName("android.view.WindowManager", false, classLoader),
        )
        return classes.filterNotTo(LinkedHashSet()) { clazz -> clazz.isInterface }
    }

    @JvmStatic
    fun buildProbeLog(methodName: String, result: Any?): String =
        if (result == null) buildProbeLog(methodName, "null", null)
        else buildProbeLog(methodName, result.javaClass.name, extractBoundsSummary(result))

    @JvmStatic
    fun buildProbeLog(methodName: String, resultType: String, boundsSummary: String?): String {
        if (boundsSummary.isNullOrEmpty()) return "WindowManager probe($methodName): result=$resultType"
        return "WindowManager probe($methodName): result=$resultType, bounds=$boundsSummary"
    }

    private fun extractBoundsSummary(result: Any?): String? {
        if (result == null) return null
        return try {
            val bounds = result.javaClass.getMethod("getBounds").invoke(result)
            if (bounds is Rect) "${bounds.width()}x${bounds.height()}" else null
        } catch (_: NoSuchMethodException) {
            null
        } catch (_: IllegalAccessException) {
            null
        } catch (_: InvocationTargetException) {
            null
        }
    }

    private fun hookProbeMethod(
        xposed: HookBackend,
        windowManagerClass: Class<*>,
        methodName: String
    ) {
        val method: Method = windowManagerClass.getMethod(methodName)
        try {
            xposed.hook(method)
                .setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    logProbe(methodName, result)
                    result
                }
        } catch (throwable: Throwable) {
            DpisLog.i(
                "WindowManager probe hook skipped: " + windowManagerClass.name + "#" + methodName +
                        ", error=" + throwable.javaClass.simpleName,
            )
        }
    }

    private fun logProbe(methodName: String, result: Any?) {
        if (LOG_COUNT.incrementAndGet() > MAX_LOGS) {
            return
        }
        val message = appendCaller(buildProbeLog(methodName, result))
        if (message == lastLog) {
            return
        }
        lastLog = message
        DpisLog.i(message)
    }

    private fun appendCaller(message: String): String {
        val caller = CallerTrace.capture(targetPackageName) ?: return message
        return "$message, caller=$caller"
    }
}
