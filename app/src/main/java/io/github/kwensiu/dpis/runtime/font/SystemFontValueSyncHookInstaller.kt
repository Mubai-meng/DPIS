package io.github.kwensiu.dpis.runtime.font

import android.content.ContentResolver
import android.util.Log
import io.github.kwensiu.dpis.BuildConfig
import io.github.kwensiu.dpis.config.DpisConfigStore
import io.github.kwensiu.dpis.diagnostics.DpisLog
import io.github.kwensiu.dpis.diagnostics.RuntimeEvents
import io.github.kwensiu.dpis.runtime.ProcessScopedInstallGate
import io.github.kwensiu.dpis.runtime.hooks.HookBackend
import io.github.kwensiu.dpis.runtime.hooks.HookCapabilities
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile

/**
 * Reports the DPIS font target as the target app's own `Settings.System.font_scale` value.
 *
 * The hooks are installed only in the configured app process, so other applications and the real
 * system setting keep the system base. Reads are answered from the value captured at install time
 * (process start), matching every other font route; a configuration change needs a target process
 * restart, exactly like the rest of the font plan.
 *
 * Writes to the same key are swallowed on purpose. An app that reads the target and writes it
 * back would otherwise change the real global setting, scaling every application on the device.
 */
object SystemFontValueSyncHookInstaller {
    private const val BRIDGE_LOG_PREFIX = "DPIS "
    private const val LOG_KEY_PREFIX = "font"

    private const val HOOK_ID_GET_FOR_USER = "settings_system_font_scale_get_for_user"
    private const val HOOK_ID_GET_STRING = "settings_system_font_scale_get_string"
    private const val HOOK_ID_PUT_FOR_USER = "settings_system_font_scale_put_for_user"
    private const val HOOK_ID_PUT_STRING = "settings_system_font_scale_put_string"

    private const val NAME_ARG_INDEX = 1
    private const val VALUE_ARG_INDEX = 2

    @Volatile
    private var installedPid = -1

    private val LAST_MESSAGES = ConcurrentHashMap<String, String>()

    @JvmStatic
    fun resetForHotReload() {
        installedPid = -1
    }

    @JvmStatic
    fun install(
        xposed: HookBackend,
        packageName: String?,
        store: DpisConfigStore?,
        apiCapabilities: HookCapabilities,
    ) {
        if (packageName.isNullOrBlank() || store == null) {
            return
        }
        if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) {
            return
        }
        synchronized(SystemFontValueSyncHookInstaller::class.java) {
            if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) {
                return
            }
            val targetFactor = SystemFontValueSync.resolveTargetFactor(
                store.getTargetFontApplyMode(packageName),
                store.getTargetFontScalePercent(packageName),
                store.isSystemServerHooksEnabled(),
            ) ?: return
            if (!store.isSettingsValueSyncEnabled(packageName)) {
                DpisLog.i(
                    "DPIS_FONT settings value sync disabled by package switch: package="
                            + packageName,
                )
                return
            }
            val targetValue = SystemFontValueSync.formatValue(targetFactor)
            val bootClassLoader = ClassLoader.getSystemClassLoader()
            val settingsSystemClass = Class.forName(
                "android.provider.Settings\$System",
                false,
                bootClassLoader,
            )
            // `getString` / `getInt` / `getFloat` / `getLong` all end in `getStringForUser`, and
            // `putString` / `putInt` / `putFloat` / `putLong` all end in `putStringForUser`; on
            // ColorOS the plain `getString` / `putString` entries are only one of several front
            // doors and `getFloat` / `putFloat` bypass them entirely, so the `*ForUser` methods are
            // the real funnel and the plain entries stay as a second net.
            val readHooks = hookReads(
                xposed,
                settingsSystemClass,
                apiCapabilities,
                packageName,
                targetValue,
            )
            val writeHooks = hookWrites(
                xposed,
                settingsSystemClass,
                apiCapabilities,
                packageName,
                targetValue,
            )
            if (readHooks + writeHooks == 0) {
                DpisLog.i(
                    "Settings value sync unavailable: package=" + packageName
                            + ", no Settings\$System entry could be hooked",
                )
                return
            }
            installedPid = ProcessScopedInstallGate.currentPid()
            DpisLog.i(
                "Settings value sync ready: package=" + packageName
                        + ", readHooks=" + readHooks + ", writeHooks=" + writeHooks
                        + ", value=" + targetValue,
            )
            bridgeLog(
                xposed,
                "DPIS_FONT settings value sync ready: package=" + packageName
                        + ", value=" + targetValue,
            )
            RuntimeEvents.recordHotReload(
                packageName,
                "font",
                "installed",
                "settings value sync ready: value=" + targetValue,
            )
        }
    }

    private fun hookReads(
        xposed: HookBackend,
        settingsSystemClass: Class<*>,
        apiCapabilities: HookCapabilities,
        packageName: String,
        targetValue: String,
    ): Int = hookFontScaleRead(
        xposed,
        settingsSystemClass,
        apiCapabilities,
        packageName,
        targetValue,
        "getStringForUser",
        arrayOf(ContentResolver::class.java, String::class.java, Integer.TYPE),
        HOOK_ID_GET_FOR_USER,
    ) + hookFontScaleRead(
        xposed,
        settingsSystemClass,
        apiCapabilities,
        packageName,
        targetValue,
        "getString",
        arrayOf(ContentResolver::class.java, String::class.java),
        HOOK_ID_GET_STRING,
    )

    private fun hookWrites(
        xposed: HookBackend,
        settingsSystemClass: Class<*>,
        apiCapabilities: HookCapabilities,
        packageName: String,
        targetValue: String,
    ): Int = hookFontScaleWrite(
        xposed,
        settingsSystemClass,
        apiCapabilities,
        packageName,
        targetValue,
        "putStringForUser",
        arrayOf(ContentResolver::class.java, String::class.java, String::class.java, Integer.TYPE),
        HOOK_ID_PUT_FOR_USER,
    ) + hookFontScaleWrite(
        xposed,
        settingsSystemClass,
        apiCapabilities,
        packageName,
        targetValue,
        "putString",
        arrayOf(ContentResolver::class.java, String::class.java, String::class.java),
        HOOK_ID_PUT_STRING,
    )

    private fun hookFontScaleRead(
        xposed: HookBackend,
        settingsSystemClass: Class<*>,
        apiCapabilities: HookCapabilities,
        packageName: String,
        targetValue: String,
        methodName: String,
        parameterTypes: Array<Class<*>>,
        hookId: String,
    ): Int {
        val method = resolveMethod(settingsSystemClass, methodName, parameterTypes) ?: return 0
        return try {
            apiCapabilities.applyStableHookId<HookBackend.HookBuilder>(
                xposed.hook(method)
                    .setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE),
                hookId,
            ).intercept { chain: HookBackend.Chain ->
                val name = chain.getArg(NAME_ARG_INDEX) as? String
                if (!SystemFontValueSync.isFontScaleKey(name)) {
                    return@intercept chain.proceed()
                }
                logIfChanged(
                    buildLogKey(packageName, "get"),
                    "DPIS_FONT settings font_scale read override: package=" + packageName
                            + ", value=" + targetValue,
                )
                targetValue
            }
            1
        } catch (throwable: Throwable) {
            DpisLog.i(
                "settings font_scale read hook skipped: " + methodName
                        + ", error=" + throwable.javaClass.simpleName,
            )
            0
        }
    }

    private fun hookFontScaleWrite(
        xposed: HookBackend,
        settingsSystemClass: Class<*>,
        apiCapabilities: HookCapabilities,
        packageName: String,
        targetValue: String,
        methodName: String,
        parameterTypes: Array<Class<*>>,
        hookId: String,
    ): Int {
        val method = resolveMethod(settingsSystemClass, methodName, parameterTypes) ?: return 0
        return try {
            apiCapabilities.applyStableHookId<HookBackend.HookBuilder>(
                xposed.hook(method)
                    .setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE),
                hookId,
            ).intercept { chain: HookBackend.Chain ->
                val name = chain.getArg(NAME_ARG_INDEX) as? String
                if (!SystemFontValueSync.isFontScaleKey(name)) {
                    return@intercept chain.proceed()
                }
                val incoming = chain.getArg(VALUE_ARG_INDEX) as? String
                // Report success without writing: the real global setting must stay at the
                // system base for every other application.
                logIfChanged(
                    buildLogKey(packageName, "put"),
                    "DPIS_FONT settings font_scale write swallowed: package=" + packageName
                            + ", incoming=" + incoming + ", kept=" + targetValue,
                )
                true
            }
            1
        } catch (throwable: Throwable) {
            DpisLog.i(
                "settings font_scale write hook skipped: " + methodName
                        + ", error=" + throwable.javaClass.simpleName,
            )
            0
        }
    }

    private fun resolveMethod(
        settingsSystemClass: Class<*>,
        methodName: String,
        parameterTypes: Array<Class<*>>,
    ): java.lang.reflect.Method? = try {
        settingsSystemClass.getDeclaredMethod(methodName, *parameterTypes)
    } catch (missing: NoSuchMethodException) {
        DpisLog.i("settings font_scale hook target absent: " + methodName)
        null
    }

    private fun logIfChanged(key: String, message: String) {
        if (!DpisLog.isLogEnabled()) return
        val previous = LAST_MESSAGES.put(key, message)
        if (message != previous) {
            DpisLog.i(message)
        }
    }

    private fun buildLogKey(packageName: String, suffix: String): String =
        packageName + ":" + LOG_KEY_PREFIX + ":" + suffix

    private fun bridgeLog(xposed: HookBackend?, message: String) {
        if (xposed == null || (!BuildConfig.DEBUG && !DpisLog.isLoggingEnabled())) {
            return
        }
        try {
            xposed.log(Log.INFO, DpisLog.TAG, BRIDGE_LOG_PREFIX + message)
        } catch (ignored: Throwable) {
            // Bridge evidence must not affect target app behavior.
        }
    }
}
