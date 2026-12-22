package io.github.kwensiu.dpis.runtime.font

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.res.AssetManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Choreographer
import android.view.View
import io.github.kwensiu.dpis.BuildConfig
import io.github.kwensiu.dpis.config.DpisConfigStore
import io.github.kwensiu.dpis.diagnostics.DpisLog
import io.github.kwensiu.dpis.fonts.hookdomain.Registry
import io.github.kwensiu.dpis.fonts.library.file.FlutterTypefaceAssetResolver
import io.github.kwensiu.dpis.fonts.library.file.FlutterTypefaceAssetResolver.Resolved
import io.github.kwensiu.dpis.fonts.library.store.LibraryStore
import io.github.kwensiu.dpis.fonts.runtime.FontApplyMode
import io.github.kwensiu.dpis.runtime.hooks.HookBackend
import io.github.kwensiu.dpis.runtime.window.ViewRootImplSignatures
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.IOException
import java.lang.reflect.Method
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

// This class retains the existing Java probe implementation during the language-only migration.
@Suppress(
    "MagicNumber",
    "MaxLineLength",
    "NestedBlockDepth",
    "LoopWithTooManyJumpStatements",
    "ReturnCount",
    "TooGenericExceptionCaught",
    "TooManyFunctions",
)
class HyperOsFlutterFontHookInstaller private constructor() {
    companion object {
        @Volatile
        private var typefaceAssetReplacementReady = false

        private fun probesEnabled(): Boolean = BuildConfig.DEBUG || DpisLog.isLoggingEnabled()

        private const val FLUTTER_MARKER = "flutter"
        private const val MAX_FLUTTER_VIEW_ATTACH_PROBES = 8
        private const val MAX_FRAME_PROBES = 12
        private val FLUTTER_VIEW_ATTACH_PROBE_BUDGET = ProbeBudget(MAX_FLUTTER_VIEW_ATTACH_PROBES)
        private val FLUTTER_VIEW_ATTACH_PROBE_INSTALLED = AtomicBoolean()
        private val FRAME_PROBE_BUDGET = ProbeBudget(MAX_FRAME_PROBES)
        private const val MAX_VIEW_ROOT_PROBES = 16
        private val VIEW_ROOT_PROBE_BUDGET = ProbeBudget(MAX_VIEW_ROOT_PROBES)
        private val VIEW_ROOT_PROBE_INSTALLED = AtomicBoolean()
        private const val MAX_HANDLER_PROBES = 12
        private val HANDLER_PROBE_BUDGET = ProbeBudget(MAX_HANDLER_PROBES)
        private val HANDLER_PROBE_INSTALLED = AtomicBoolean()
        private val ASSET_MANAGER_PROBE_INSTALLED = AtomicBoolean()
        private val ASSET_MANAGER_PROBE_BUDGET = ProbeBudget(12)
        private const val MAX_ACTIVITY_RESUME_PROBES = 8
        private val ACTIVITY_RESUME_PROBE_BUDGET = ProbeBudget(MAX_ACTIVITY_RESUME_PROBES)

        /**
         * Not created until a probe is actually scheduled, so a process that never
         * enables probes does not keep a scheduler thread alive for its lifetime.
         */
        private fun flutterProbeExecutor(): ScheduledExecutorService =
            FlutterProbeExecutorHolder.INSTANCE

        private object FlutterProbeExecutorHolder {
            val INSTANCE: ScheduledExecutorService =
                Executors.newSingleThreadScheduledExecutor { runnable ->
                    Thread(runnable, "dpis-flutter-probe").apply { isDaemon = true }
                }
        }

        /**
         * One-shot probe allowance.
         *
         * These probes hang off framework methods that run per message, per frame,
         * or per asset open and stay installed for the whole process lifetime.
         * `AtomicInteger.getAndDecrement()` is a locked read-modify-write, so paying
         * it after the allowance is exhausted is pure cache-line contention on the
         * app's busiest threads; the counter also wraps past `Integer.MIN_VALUE`
         * and silently re-enables the probe. The volatile flag turns the exhausted
         * path into a single plain read and the counter stops at zero.
         */
        private class ProbeBudget(max: Int) {
            private val remainingCount = AtomicInteger(max)
            @Volatile
            private var exhausted = false

            fun tryAcquire(): Boolean {
                if (exhausted) {
                    return false
                }
                if (remainingCount.getAndDecrement() > 0) {
                    return true
                }
                exhausted = true
                return false
            }

            fun isExhausted(): Boolean = exhausted

            fun remaining(): Int {
                val value = remainingCount.get()
                return if (value > 0) value else 0
            }
        }

        @JvmStatic
        fun install(
            xposed: HookBackend?,
            packageName: String?,
            store: DpisConfigStore?,
        ) {
            if (store == null || packageName == null) return
            val baseFontScalePercent = store.getTargetFontScalePercent(packageName)
            if (baseFontScalePercent == null || baseFontScalePercent <= 0) return
            val targetFontMode = store.getTargetFontApplyMode(packageName)
            if (!FontApplyMode.isEnabled(targetFontMode)) return
            val targetFontScalePercent = FontScaleOverride.resolveDomainScalePercent(
                store,
                packageName,
                Registry.ID_HYPEROS_NATIVE_FLUTTER,
            ) ?: baseFontScalePercent
            installConfigured(xposed, packageName, targetFontScalePercent, true, "font-scale")
        }

        /** Installs typeface asset probing without changing native font-scale configuration. */
        @JvmStatic
        fun installTypefaceProbe(
            xposed: HookBackend?,
            packageName: String?,
            typefaceId: String?,
            fontLibrary: LibraryStore?,
        ) {
            typefaceAssetReplacementReady = false
            if (!probesEnabled() || packageName.isNullOrBlank()) return
            typefaceId ?: run {
                clearTypefaceAssetReplacement()
                return
            }
            FlutterProcessCacheDirectory.withDirectory(xposed, packageName) { cacheDirectory ->
                configureTypefaceProbe(packageName, typefaceId, fontLibrary, cacheDirectory)
                try {
                    installProbes(xposed, packageName, "typeface", configurationApplied = false)
                } catch (throwable: Throwable) {
                    DpisLog.e("DPIS_FONT Flutter typeface probe setup failed: package=$packageName", throwable)
                }
            }
        }

        @JvmStatic
        fun resolveTypefaceAsset(
            typefaceId: String?,
            fontLibrary: LibraryStore?,
        ): Resolved? = resolveTypefaceAsset(typefaceId, fontLibrary, FlutterProcessCacheDirectory.current())

        @JvmStatic
        fun resolveTypefaceAsset(
            typefaceId: String?,
            fontLibrary: LibraryStore?,
            contextCacheDirectory: File?,
        ): FlutterTypefaceAssetResolver.Resolved? {
            val selectedDirectory =
                FlutterTypefaceAssetResolver.selectTemporaryDirectory(
                    FlutterProcessCacheDirectory.applicationCacheDirectory(),
                    contextCacheDirectory,
                    DpisLog::i,
                )
            return FlutterTypefaceAssetResolver.resolveInDirectory(
                typefaceId,
                { fontLibrary?.resolveFontFile(typefaceId) },
                selectedDirectory,
            )
        }

        @JvmStatic
        fun resetForHotReload() {
            FlutterProcessCacheDirectory.resetForHotReload()
            clearTypefaceAssetReplacement()
        }

        private fun configureTypefaceProbe(
            packageName: String,
            typefaceId: String,
            fontLibrary: LibraryStore?,
            cacheDirectory: File,
        ) {
            try {
                resolveTypefaceAsset(typefaceId, fontLibrary, cacheDirectory).use { resolved ->
                    typefaceAssetReplacementReady = resolved != null &&
                        configureTypefaceAssetReplacement(packageName, resolved.file.absolutePath)
                    if (!typefaceAssetReplacementReady) {
                        clearTypefaceAssetReplacement()
                        DpisLog.i(
                            "DPIS_FONT Flutter typeface asset replacement unavailable: package=$packageName, reason=no-valid-font-candidate, typefaceId=$typefaceId",
                        )
                    }
                }
            } catch (throwable: Throwable) {
                clearTypefaceAssetReplacement()
                DpisLog.e("DPIS_FONT Flutter typeface asset replacement configure failed: package=$packageName", throwable)
            }
        }

        @JvmStatic
        fun configureTypefaceAssetReplacement(
            packageName: String?,
            fontPath: String?,
        ): Boolean {
            try {
                typefaceAssetReplacementReady =
                    nativeCall("configureTypeface package=$packageName") {
                        configureTypeface(packageName, fontPath)
                    }
                typefaceAssetReplacementReady.takeIf { !it }?.let {
                    clearTypefaceAssetReplacement()
                }
                return typefaceAssetReplacementReady
            } catch (throwable: Throwable) {
                clearTypefaceAssetReplacement()
                DpisLog.e("DPIS_FONT Flutter typeface asset replacement configure failed: package=$packageName", throwable)
                return false
            }
        }

        @JvmStatic
        fun clearTypefaceAssetReplacement() {
            typefaceAssetReplacementReady = false
            if (FlutterNativeLibrary.isLoaded()) {
                nativeCall("clearTypeface") { clearTypeface() }
            }
        }

        @JvmStatic
        fun isTypefaceAssetReplacementReady(): Boolean = typefaceAssetReplacementReady

        private fun installConfigured(
            xposed: HookBackend?,
            packageName: String?,
            targetFontScalePercent: Int,
            enableFontScale: Boolean,
            reason: String,
        ) {
            if (packageName.isNullOrBlank()) return
            try {
                nativeCall("configure package=$packageName reason=$reason") {
                    configure(packageName, targetFontScalePercent, enableFontScale, DpisLog::class.java)
                }
                installProbes(xposed, packageName, reason, configurationApplied = true)
                if (probesEnabled()) {
                    DpisLog.i(
                        "DPIS_FONT Flutter native font probe configured: package=$packageName, " +
                            "reason=$reason, targetFontScalePercent=$targetFontScalePercent, " +
                            "fontScaleOverride=$enableFontScale",
                    )
                }
            } catch (throwable: Throwable) {
                DpisLog.e("DPIS_FONT Flutter native font probe configure failed: package=$packageName, reason=$reason", throwable)
            }
        }

        private fun installProbes(
            xposed: HookBackend?,
            packageName: String,
            reason: String,
            configurationApplied: Boolean,
        ) {
            installRuntimeLibraryProbe(xposed, packageName)
            installFlutterViewAttachProbe(xposed, packageName)
            installDebugOnlyProbes(xposed, packageName)
            if (probesEnabled()) {
                if (configurationApplied) {
                    logGenericFlutterProbe(packageName, "post-configure-$reason")
                }
                scheduleDelayedGenericFlutterProbe(packageName)
                logGenericFlutterProbe(packageName, "post-install-$reason")
            }
        }

        private fun installDebugOnlyProbes(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (!probesEnabled()) return
            scheduleMainThreadGenericFlutterProbe(packageName)
            scheduleOneShotThreadGenericFlutterProbe(packageName)
            scheduleLateMapsProbe(packageName)
            installActivityResumeProbe(xposed, packageName)
            installFrameProbe(xposed, packageName)
            installViewRootTraversalProbe(xposed, packageName)
            installHandlerDispatchProbe(xposed, packageName)
            installAssetManagerProbe(xposed, packageName)
        }

        // AssetManager's internal probe is intentionally hooked for OEM compatibility; no public hook point exposes it.
        @Suppress("DiscouragedPrivateApi")
        private fun installAssetManagerProbe(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (xposed == null || !ASSET_MANAGER_PROBE_INSTALLED.compareAndSet(false, true)) return
            try {
                hookAssetManagerMethod(
                    xposed,
                    AssetManager::class.java.getDeclaredMethod("open", String::class.java, Int::class.javaPrimitiveType),
                    packageName,
                    "open",
                )
                hookAssetManagerMethod(
                    xposed,
                    AssetManager::class.java.getDeclaredMethod("openFd", String::class.java),
                    packageName,
                    "openFd",
                )
                hookAssetManagerMethod(
                    xposed,
                    AssetManager::class.java
                        .getDeclaredMethod("openNonAsset", Int::class.javaPrimitiveType, String::class.java, Int::class.javaPrimitiveType),
                    packageName,
                    "openNonAsset",
                )
                hookAssetManagerMethod(
                    xposed,
                    AssetManager::class.java.getDeclaredMethod("openNonAssetFd", Int::class.javaPrimitiveType, String::class.java),
                    packageName,
                    "openNonAssetFd",
                )
                DpisLog.i("DPIS_FONT Flutter Java AssetManager probe ready for $packageName")
            } catch (throwable: Throwable) {
                ASSET_MANAGER_PROBE_INSTALLED.set(false)
                DpisLog.e("DPIS_FONT Flutter Java AssetManager probe failed for $packageName", throwable)
            }
        }

        private fun hookAssetManagerMethod(
            xposed: HookBackend,
            method: Method,
            packageName: String,
            methodName: String,
        ) {
            xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed()
                // Asset opens happen for every asset in the process. Once the
                // allowance is spent, skip the argument scan entirely instead
                // of calling toString() on every parameter.
                if (ASSET_MANAGER_PROBE_BUDGET.isExhausted()) {
                    return@intercept result
                }
                for (argument in chain.args) {
                    if (argument is String && isFontAssetName(argument)) {
                        if (ASSET_MANAGER_PROBE_BUDGET.tryAcquire()) {
                            DpisLog
                                .i(
                                    "DPIS_FONT Flutter Java asset open observed: package=$packageName, method=$methodName, asset=$argument",
                                )
                        }
                        break
                    }
                }
                result
            }
        }

        private fun isFontAssetName(name: String): Boolean {
            // Called for every asset open until the probe allowance is spent, so it
            // must not build a lowercased copy of the name.
            return endsWithIgnoreCase(name, ".ttf") ||
                endsWithIgnoreCase(name, ".otf") ||
                endsWithIgnoreCase(name, ".ttc")
        }

        private fun endsWithIgnoreCase(text: String, suffix: String): Boolean {
            val offset = text.length - suffix.length
            return offset >= 0 && text.regionMatches(offset, suffix, 0, suffix.length, ignoreCase = true)
        }

        private fun installHandlerDispatchProbe(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (xposed == null || !HANDLER_PROBE_INSTALLED.compareAndSet(false, true)) return
            try {
                val method = Handler::class.java.getDeclaredMethod("dispatchMessage", Message::class.java)
                xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE).intercept { chain ->
                    val result = chain.proceed()
                    // dispatchMessage runs for every message on every handler
                    // in the process; after the allowance is spent this must
                    // stay a single plain read.
                    if (HANDLER_PROBE_BUDGET.tryAcquire()) {
                        logGenericFlutterProbe(packageName, "handler-${HANDLER_PROBE_BUDGET.remaining()}")
                    }
                    result
                }
                DpisLog.i("DPIS_FONT Handler dispatch Flutter probe ready for $packageName")
            } catch (throwable: Throwable) {
                HANDLER_PROBE_INSTALLED.set(false)
                DpisLog.e("DPIS_FONT Handler dispatch Flutter probe failed for $packageName", throwable)
            }
        }

        // ViewRootImpl is an internal framework traversal hook target; no public method has the same dispatch boundary.
        @SuppressLint("SoonBlockedPrivateApi")
        @Suppress("PrivateApi")
        private fun installViewRootTraversalProbe(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (xposed == null || !VIEW_ROOT_PROBE_INSTALLED.compareAndSet(false, true)) return
            try {
                val viewRootImplClass = Class.forName("android.view.ViewRootImpl", false, ClassLoader.getSystemClassLoader())
                // Android 17 changed performTraversals() to performTraversals(long); resolve by
                // shape so this probe keeps working on ColorOS 17 as well as HyperOS.
                val method = ViewRootImplSignatures.resolvePerformTraversals(viewRootImplClass)
                if (method == null) {
                    VIEW_ROOT_PROBE_INSTALLED.set(false)
                    DpisLog.i(
                        "DPIS_FONT ViewRoot traversal Flutter probe skipped: " +
                            "performTraversals unavailable for $packageName",
                    )
                    return
                }
                xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE).intercept { chain ->
                    val result = chain.proceed()
                    if (VIEW_ROOT_PROBE_BUDGET.tryAcquire()) {
                        logGenericFlutterProbe(packageName, "view-root-${VIEW_ROOT_PROBE_BUDGET.remaining()}")
                    }
                    result
                }
                DpisLog.i("DPIS_FONT ViewRoot traversal Flutter probe ready for $packageName")
            } catch (throwable: Throwable) {
                VIEW_ROOT_PROBE_INSTALLED.set(false)
                DpisLog.e("DPIS_FONT ViewRoot traversal Flutter probe failed for $packageName", throwable)
            }
        }

        private fun installFrameProbe(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (xposed == null) return
            for (method in Choreographer::class.java.declaredMethods) {
                if (!isChoreographerFrameMethod(method)) continue
                try {
                    xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE).intercept { chain ->
                        val result = chain.proceed()
                        if (FRAME_PROBE_BUDGET.tryAcquire()) {
                            logGenericFlutterProbe(packageName, "frame-${FRAME_PROBE_BUDGET.remaining()}")
                        }
                        result
                    }
                    DpisLog.i("DPIS_FONT Choreographer frame Flutter probe ready: method=${method.name} for $packageName")
                    return
                } catch (throwable: Throwable) {
                    DpisLog.e("DPIS_FONT Choreographer frame Flutter probe failed: method=${method.name} for $packageName", throwable)
                }
            }
        }

        private fun isChoreographerFrameMethod(method: Method): Boolean {
            if (method.name != "doFrame") return false
            val parameterTypes = method.parameterTypes
            return parameterTypes.isNotEmpty() && parameterTypes[0] == java.lang.Long.TYPE
        }

        private fun installActivityResumeProbe(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (xposed == null) return
            try {
                val method = Activity::class.java.getDeclaredMethod("onResume")
                xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE).intercept { chain ->
                    val result = chain.proceed()
                    // Every resume used to run the status probe, which calls
                    // into native code and may read /proc/self/maps, on the
                    // UI thread. Bound it like the other probes.
                    if (ACTIVITY_RESUME_PROBE_BUDGET.tryAcquire()) {
                        logGenericFlutterProbe(packageName, "activity-resume")
                    }
                    result
                }
                DpisLog.i("DPIS_FONT Activity resume Flutter probe ready for $packageName")
            } catch (throwable: Throwable) {
                DpisLog.e("DPIS_FONT Activity resume Flutter probe failed for $packageName", throwable)
            }
        }

        /**
         * Installs the `View.onAttachedToWindow()` observer once per process.
         *
         * `installConfigured` is reached from both `install()` (reason "font-scale")
         * and `installTypefaceProbe()` (reason "typeface"), so an app that has both
         * a typeface override and a font-size target configured used to install two
         * identical hooks on the same framework method and paid the intercept twice
         * for every view attach.
         */
        private fun installFlutterViewAttachProbe(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (xposed == null || !FLUTTER_VIEW_ATTACH_PROBE_INSTALLED.compareAndSet(false, true)) {
                return
            }
            try {
                val method = View::class.java.getDeclaredMethod("onAttachedToWindow")
                xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE).intercept { chain ->
                    val result = chain.proceed()
                    val view = chain.thisObject
                    if (view != null && isFlutterViewClassName(view.javaClass.name) &&
                        FLUTTER_VIEW_ATTACH_PROBE_BUDGET.tryAcquire()
                    ) {
                        logGenericFlutterProbe(packageName, "flutter-view-attached ${view.javaClass.name}")
                    }
                    result
                }
                DpisLog.i("DPIS_FONT Flutter view attach probe ready for $packageName")
            } catch (throwable: Throwable) {
                FLUTTER_VIEW_ATTACH_PROBE_INSTALLED.set(false)
                DpisLog.e("DPIS_FONT Flutter view attach probe failed for $packageName", throwable)
            }
        }

        @JvmStatic
        fun isFlutterViewClassNameForTest(className: String?): Boolean = isFlutterViewClassName(className)

        /**
         * Matches "flutter" anywhere in the class name, without allocating.
         *
         * This runs for *every* `View.onAttachedToWindow()` in the process, not just
         * for TextView, so the previous `lowercase().contains(...)` built a throwaway
         * String on the UI thread per attach - the same defect already fixed in
         * [isFontAssetName]. `regionMatches(ignoreCase)` walks the existing char
         * array, so the result is identical and the allocation is gone.
         */
        private fun isFlutterViewClassName(className: String?): Boolean {
            if (className == null || className.length < FLUTTER_MARKER.length) {
                return false
            }
            val last = className.length - FLUTTER_MARKER.length
            for (index in 0..last) {
                if (className.regionMatches(index, FLUTTER_MARKER, 0, FLUTTER_MARKER.length, ignoreCase = true)) {
                    return true
                }
            }
            return false
        }

        private fun <T> nativeCall(
            stage: String,
            call: () -> T,
        ): T =
            FlutterNativeLibrary.call(
                stage = stage,
                callerClass = Companion::class.java,
                jniOwnerClass = HyperOsFlutterFontHookInstaller::class.java,
                resolveLibraryPath = ::resolveExtractedNativeLibraryPath,
                call = call,
            )

        private fun resolveExtractedNativeLibraryPath(): String? {
            val moduleApkPath = resolveModuleApkPath()
            if (moduleApkPath.isNullOrEmpty()) return null
            val installDir = File(moduleApkPath).parentFile ?: return null
            for (abi in Build.SUPPORTED_ABIS) {
                for (nativeDir in nativeDirectoryNamesForAbi(abi)) {
                    val candidate = File(File(File(installDir, "lib"), nativeDir), "libdpis_native.so")
                    if (candidate.isFile) return candidate.absolutePath
                }
            }
            return null
        }

        private fun resolveModuleApkPath(): String? {
            val classLoader = HyperOsFlutterFontHookInstaller::class.java.classLoader ?: return null
            return parseModuleApkPathForTest(classLoader.toString())
        }

        @JvmStatic
        fun parseModuleApkPathForTest(classLoaderText: String?): String? {
            if (classLoaderText.isNullOrEmpty()) return null
            val marker = "module="
            var start = classLoaderText.indexOf(marker)
            if (start < 0) return null
            start += marker.length
            var end = classLoaderText.indexOf(',', start)
            if (end < 0) end = classLoaderText.indexOf(']', start)
            if (end < 0) end = classLoaderText.length
            val path = classLoaderText.substring(start, end).trim()
            return path.takeIf { it.endsWith(".apk") }
        }

        @JvmStatic
        fun nativeDirectoryNamesForAbi(abi: String): Array<String> =
            when (abi) {
                "arm64-v8a" -> arrayOf("arm64", "arm64-v8a")
                "armeabi-v7a" -> arrayOf("arm", "armeabi-v7a")
                else -> arrayOf(abi)
            }

        private fun installRuntimeLibraryProbe(
            xposed: HookBackend?,
            packageName: String,
        ) {
            if (xposed == null) return
            for (method in Runtime::class.java.declaredMethods) {
                if (!isRuntimeLoadMethod(method)) continue
                try {
                    xposed.hook(method).setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE).intercept { chain ->
                        val result = chain.proceed()
                        val loadedName = findLoadedLibraryName(chain.args)
                        if (isFlutterLibraryName(loadedName)) {
                            nativeCall("onRuntimeLibraryLoaded package=$packageName library=$loadedName") {
                                onRuntimeLibraryLoaded(packageName, loadedName)
                            }
                            logGenericFlutterProbe(packageName, "runtime-load $loadedName")
                        }
                        result
                    }
                    DpisLog.i("DPIS_FONT Flutter runtime library probe ready: method=${method.name} for $packageName")
                } catch (throwable: Throwable) {
                    DpisLog.e("DPIS_FONT Flutter runtime library probe failed: method=${method.name} for $packageName", throwable)
                }
            }
        }

        private fun isRuntimeLoadMethod(method: Method): Boolean {
            if (method.name != "loadLibrary0" && method.name != "load0") return false
            val parameterTypes = method.parameterTypes
            return parameterTypes.size >= 2 && parameterTypes.last() == String::class.java
        }

        private fun findLoadedLibraryName(args: List<Any?>?): String {
            if (args == null) return ""
            for (i in args.indices.reversed()) if (args[i] is String) return args[i] as String
            return ""
        }

        @JvmStatic
        fun isFlutterLibraryNameForTest(name: String?): Boolean = isFlutterLibraryName(name)

        private fun isFlutterLibraryName(name: String?): Boolean {
            if (name.isNullOrEmpty()) return false
            return name == "flutter" || name.endsWith("/libflutter.so") || name.endsWith("\\libflutter.so") || name == "libflutter.so" ||
                name.endsWith("/libhyper_os_flutter.so") ||
                name.endsWith("\\libhyper_os_flutter.so") ||
                name == "libhyper_os_flutter.so"
        }

        private fun logGenericFlutterProbe(
            packageName: String,
            source: String,
        ) {
            try {
                var status =
                    nativeCall("genericFlutterProbeStatus") {
                        genericFlutterProbeStatus(packageName, source)
                    }
                if (parseFlutterBaseForTest(status) == 0L) {
                    val mapsBase = findMappedLibraryBaseForTest("libflutter.so")
                    if (mapsBase != 0L) status += " javaMapsBase=$mapsBase"
                }
                DpisLog.i("DPIS_FONT $status")
            } catch (throwable: Throwable) {
                DpisLog.e("DPIS_FONT Generic Flutter probe status failed: package=$packageName, source=$source", throwable)
            }
        }

        private fun scheduleDelayedGenericFlutterProbe(packageName: String) {
            for (delay in longArrayOf(500L, 1500L, 3500L, 7000L)) {
                flutterProbeExecutor().schedule({ logGenericFlutterProbe(packageName, "delayed-${delay}ms") }, delay, TimeUnit.MILLISECONDS)
            }
        }

        private fun scheduleOneShotThreadGenericFlutterProbe(packageName: String) {
            // Reuse the scheduled executor instead of parking a dedicated thread on
            // an 8s sleep: the probe point is identical and one less thread is
            // created per hooked Flutter process.
            flutterProbeExecutor().schedule(
                { logGenericFlutterProbe(packageName, "thread-delayed-8000ms") },
                8000L,
                TimeUnit.MILLISECONDS,
            )
            DpisLog.i("DPIS_FONT thread-delayed Flutter probe scheduled for $packageName")
        }

        private fun scheduleLateMapsProbe(packageName: String) {
            for (delay in longArrayOf(8000L, 15000L, 25000L)) {
                flutterProbeExecutor()
                    .schedule({ logMappedLibraries(packageName, "maps-delayed-${delay}ms") }, delay, TimeUnit.MILLISECONDS)
            }
        }

        private fun logMappedLibraries(
            packageName: String,
            source: String,
        ) {
            try {
                // One read for all five questions: the previous version opened and
                // parsed /proc/self/maps once per library, at eight and fifteen and
                // twenty-five seconds after install.
                val maps = readSelfMapsForProbe()
                DpisLog
                    .i(
                        "DPIS_FONT Flutter late maps probe: package=$packageName, source=$source, libapp=${maps.contains("libapp.so")}, libflutter=${maps.contains("libflutter.so")}, libdpisNative=${maps.contains("libdpis_native.so")}, webview=${maps.contains("libwebviewchromium") || maps.contains("webview")}",
                    )
            } catch (throwable: Throwable) {
                DpisLog.e("DPIS_FONT Flutter late maps probe failed: package=$packageName, source=$source", throwable)
            }
        }

        private fun readSelfMapsForProbe(): String {
            val builder = StringBuilder(64 * 1024)
            try {
                BufferedReader(FileReader("/proc/self/maps")).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        builder.append(line).append('\n')
                    }
                }
            } catch (_: IOException) {
                return ""
            }
            return builder.toString()
        }

        private fun scheduleMainThreadGenericFlutterProbe(packageName: String) {
            try {
                val handler = Handler(Looper.getMainLooper())
                for (delay in longArrayOf(500L, 1500L, 3500L, 7000L, 12000L)) {
                    handler.postDelayed({
                        // Main-thread reachability only. The status probe reads
                        // /proc/self/maps, which must not run on the UI thread while
                        // the app is starting or scrolling; the same status is
                        // collected on the background probe executor.
                        if (probesEnabled()) {
                            DpisLog.i(
                                "DPIS_FONT Flutter main-thread probe tick: package=$packageName, source=main-delayed-${delay}ms",
                            )
                        }
                    }, delay)
                }
            } catch (throwable: Throwable) {
                DpisLog.e("DPIS_FONT main-thread Flutter probe schedule failed: package=$packageName", throwable)
            }
        }

        @JvmStatic
        fun parseFlutterBaseForTest(status: String?): Long {
            if (status.isNullOrEmpty()) return 0L
            val marker = " base="
            var start = status.indexOf(marker)
            if (start < 0) return 0L
            start += marker.length
            var end = status.indexOf(' ', start)
            if (end < 0) end = status.length
            return status.substring(start, end).toLongOrNull() ?: 0L
        }

        @JvmStatic
        fun findMappedLibraryBaseForTest(libraryName: String?): Long {
            if (libraryName.isNullOrEmpty()) return 0L
            try {
                BufferedReader(FileReader("/proc/self/maps")).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.contains(libraryName) || !line.contains("r-xp")) continue
                        return parseMapsStartAddressForTest(line)
                    }
                }
            } catch (_: IOException) {
            }
            return 0L
        }

        @JvmStatic
        fun parseMapsStartAddressForTest(line: String?): Long {
            if (line.isNullOrEmpty()) return 0L
            val separator = line.indexOf('-')
            if (separator <= 0) return 0L
            return try {
                java.lang.Long.parseUnsignedLong(line.substring(0, separator), 16)
            } catch (_: NumberFormatException) {
                0L
            }
        }

        @JvmStatic
        private external fun configure(
            packageName: String?,
            targetFontScalePercent: Int,
            enabled: Boolean,
            logClass: Class<DpisLog>,
        )

        @JvmStatic
        private external fun configureTypeface(
            packageName: String?,
            fontPath: String?,
        ): Boolean

        @JvmStatic
        private external fun clearTypeface()

        @JvmStatic
        private external fun onRuntimeLibraryLoaded(
            packageName: String,
            libraryName: String,
        )

        @JvmStatic
        private external fun genericFlutterProbeStatus(
            packageName: String,
            source: String,
        ): String
    }
}
