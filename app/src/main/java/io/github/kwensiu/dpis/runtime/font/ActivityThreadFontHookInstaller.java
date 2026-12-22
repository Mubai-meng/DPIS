package io.github.kwensiu.dpis.runtime.font;

import android.content.res.Configuration;

import io.github.kwensiu.dpis.BuildConfig;
import io.github.kwensiu.dpis.config.DpisConfigStore;
import io.github.kwensiu.dpis.diagnostics.DpisLog;
import io.github.kwensiu.dpis.fonts.diagnostics.DebugStatsReporter;
import io.github.kwensiu.dpis.fonts.runtime.FontApplyMode;
import io.github.kwensiu.dpis.runtime.ProcessScopedInstallGate;
import io.github.kwensiu.dpis.runtime.hooks.HookBackend;
import io.github.kwensiu.dpis.runtime.hooks.HookCapabilities;
import io.github.kwensiu.dpis.viewport.EffectiveModeResolver;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ActivityThreadFontHookInstaller {
    private static final String BRIDGE_LOG_PREFIX = "DPIS ";
    private static final String FONT_LOG_KEY_PREFIX = "font";
    private static final String HOOK_ID_HANDLE_BIND_APPLICATION =
            "activity_thread_handle_bind_application";
    private static final String HOOK_ID_HANDLE_CONFIGURATION_CHANGED =
            "activity_thread_handle_configuration_changed";
    // The configuration-dispatch owner moved between releases: Android 14/15 keep it as the
    // ActivityThread inner class, while Android 16 (this ColorOS build included) extracted it
    // into the package-private android.app.ConfigurationController. Both are probed so the
    // re-assertion survives either layout.
    private static final String[] CONFIGURATION_CONTROLLER_CLASSES = {
            "android.app.ConfigurationController",
            "android.app.ActivityThread$ConfigurationController",
    };
    private static volatile int installedPid = -1;
    private static final Map<String, String> LAST_MESSAGES = new ConcurrentHashMap<>();

    private ActivityThreadFontHookInstaller() {
    }

    public static void resetForHotReload() {
        installedPid = -1;
    }

    // ActivityThread is an internal hook target with no public equivalent at this installation boundary.
    @SuppressWarnings("PrivateApi")
    public static void install(HookBackend xposed,
                        String packageName,
                        DpisConfigStore store,
                               HookCapabilities apiCapabilities)
            throws ReflectiveOperationException {
        if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) {
            return;
        }
        synchronized (ActivityThreadFontHookInstaller.class) {
            if (ProcessScopedInstallGate.isInstalledForCurrentProcess(installedPid)) {
                return;
            }
            ClassLoader bootClassLoader = ClassLoader.getSystemClassLoader();
            Class<?> activityThreadClass =
                    Class.forName("android.app.ActivityThread", false, bootClassLoader);
            Method handleBindApplication = resolveHandleBindApplication(activityThreadClass);
            // This is a single stable process-entry hook, so it is a good 102
            // replace target and easy to verify from runtime logs.
            apiCapabilities.applyStableHookId(
                            xposed.hook(handleBindApplication)
                                    .setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE),
                            HOOK_ID_HANDLE_BIND_APPLICATION)
                    .intercept(chain -> {
                        Object bindData = chain.getArg(0);
                        boolean changed = applyFontScaleToBindData(bindData, packageName, store);
                        Object result = chain.proceed();
                        if (changed) {
                            DebugStatsReporter.record(
                                    "font-emulation-bind",
                                    bindData.getClass().getSimpleName(),
                                    null);
                            bridgeLog(xposed, "DPIS_FONT ActivityThread bind override applied: package="
                                    + packageName + ", hookId=" + HOOK_ID_HANDLE_BIND_APPLICATION);
                        }
                        return result;
                    });
            installedPid = ProcessScopedInstallGate.currentPid();
            installConfigurationChangedHook(
                    xposed, activityThreadClass, packageName, store, apiCapabilities);
            DpisLog.i("ActivityThread font hook ready: hookId="
                    + HOOK_ID_HANDLE_BIND_APPLICATION);
            bridgeLog(xposed, "DPIS_FONT ActivityThread font hook ready: package="
                    + packageName + ", hookId=" + HOOK_ID_HANDLE_BIND_APPLICATION);
        }
    }

    public static boolean applyFontScaleToBindData(Object bindData, String packageName, DpisConfigStore store) {
        if (bindData == null) {
            return false;
        }
        Configuration config = readConfig(bindData);
        if (config == null) {
            return false;
        }
        return applyFontScaleToConfiguration(config, packageName, store, "activity-thread-bind");
    }

    /**
     * Rewrites the font scale on an app-process configuration object.
     *
     * Callers pass the process-local copy that is about to be applied to Resources, so this never
     * reaches {@code system_server} and cannot change its relaunch decision. System emulation owns
     * this value end to end, which is why both the bind entry and later configuration dispatches
     * assert the same target: a later config-dispatch otherwise re-delivers the system base and
     * makes the app observe a base/target split.
     *
     * The value comes from the same resolution the Resources write route uses, so a package the
     * Compose suppression deliberately pins to its base keeps that decision here too instead of
     * being forced back to the target by this second writer.
     *
     * Compat mode must not rewrite the configuration; its contract is to leave the framework
     * values alone and rewrite text sizes in the process.
     */
    public static boolean applyFontScaleToConfiguration(Configuration config, String packageName,
                                                        DpisConfigStore store, String suffix) {
        if (config == null || !isSystemEmulation(store, packageName)) {
            return false;
        }
        FontScaleOverride.Result fontScale = FontScaleOverride.resolveForResources(
                null, store, packageName, config.fontScale);
        if (!fontScale.changed) {
            return false;
        }
        config.fontScale = fontScale.effective;
        logIfChanged(buildFontLogKey(packageName, suffix),
                "DPIS_FONT ActivityThread " + suffix + " override: fontScale "
                        + fontScale.original + " -> " + config.fontScale);
        return true;
    }

    private static boolean isSystemEmulation(DpisConfigStore store, String packageName) {
        if (store == null) {
            return false;
        }
        String effectiveMode = EffectiveModeResolver.resolveFontMode(
                store.getTargetFontApplyMode(packageName), store.isSystemServerHooksEnabled());
        return FontApplyMode.SYSTEM_EMULATION.equals(effectiveMode);
    }

    /**
     * Re-asserts the target on later configuration dispatches.
     *
     * This entry only exists in system emulation (the planner installs this installer for the
     * activity-thread domain only), and it is the app-process counterpart of the launch-only
     * system_server write: it keeps {@code Configuration.fontScale} and the already-established
     * {@code scaledDensity} consistent without asking {@code system_server} to touch a running
     * config, which would flip {@code CONFIG_FONT_SCALE} and relaunch the activity.
     *
     * Both owners are hooked because the dispatch moved: {@code ActivityThread} keeps
     * {@code handleConfigurationChanged} only as a thin entry, while the actual dispatch runs
     * through {@code ActivityThread$ConfigurationController.handleConfigurationChanged}, which is
     * what every {@code Configuration} callback is ultimately derived from. The re-assert runs
     * before {@code chain.proceed()}, so the ColorOS configuration extension and the app's own
     * {@code onConfigurationChanged} receivers already observe the target.
     */
    private static void installConfigurationChangedHook(HookBackend xposed,
                                                        Class<?> activityThreadClass,
                                                        String packageName,
                                                        DpisConfigStore store,
                                                        HookCapabilities apiCapabilities) {
        int threadVariants = hookConfigurationChangedMethods(
                xposed, activityThreadClass, "activity-thread", packageName, store,
                apiCapabilities);
        int controllerVariants = 0;
        for (String controllerClassName : CONFIGURATION_CONTROLLER_CLASSES) {
            try {
                Class<?> controllerClass = Class.forName(controllerClassName, false,
                        activityThreadClass.getClassLoader());
                controllerVariants += hookConfigurationChangedMethods(
                        xposed, controllerClass, "configuration-controller", packageName, store,
                        apiCapabilities);
            } catch (Throwable throwable) {
                // Exactly one of the two layouts exists per release, so the other candidate is
                // always reported absent. That is the expected half of a successful probe, not a
                // failure, so it stays at debug level; only a total miss (zero variants) warns.
                DpisLog.d("ActivityThread configuration controller absent: " + controllerClassName
                        + ", error=" + throwable.getClass().getSimpleName());
            }
        }
        int installed = threadVariants + controllerVariants;
        if (installed == 0) {
            DpisLog.w("ActivityThread configuration hook unavailable: no "
                    + "handleConfigurationChanged owner could be hooked, so the runtime fontScale"
                    + " re-assert is inactive for " + packageName);
            return;
        }
        String detail = "variants=" + installed
                + " (activity-thread=" + threadVariants + ", controller=" + controllerVariants + ")";
        DpisLog.i("ActivityThread configuration hook ready: " + detail);
        bridgeLog(xposed, "DPIS_FONT ActivityThread configuration hook ready: package="
                + packageName + ", " + detail);
    }

    private static int hookConfigurationChangedMethods(HookBackend xposed,
                                                       Class<?> owner,
                                                       String ownerTag,
                                                       String packageName,
                                                       DpisConfigStore store,
                                                       HookCapabilities apiCapabilities) {
        int installed = 0;
        Method[] methods;
        try {
            methods = owner.getDeclaredMethods();
        } catch (Throwable throwable) {
            DpisLog.i("ActivityThread configuration hook skipped: owner=" + ownerTag
                    + ", error=" + throwable.getClass().getSimpleName());
            return 0;
        }
        for (Method method : methods) {
            if (!"handleConfigurationChanged".equals(method.getName())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length < 1 || params.length > 2
                    || !Configuration.class.isAssignableFrom(params[0])) {
                continue;
            }
            final String hookId = HOOK_ID_HANDLE_CONFIGURATION_CHANGED + "_" + ownerTag + "_"
                    + params.length;
            try {
                apiCapabilities.applyStableHookId(
                                xposed.hook(method)
                                        .setExceptionMode(HookBackend.ExceptionMode.PROTECTIVE),
                                hookId)
                        .intercept(chain -> {
                            Object configArg = chain.getArg(0);
                            if (configArg instanceof Configuration) {
                                applyFontScaleToConfiguration(
                                        (Configuration) configArg, packageName, store,
                                        "activity-thread-config");
                            }
                            return chain.proceed();
                        });
                installed++;
            } catch (Throwable throwable) {
                DpisLog.i("ActivityThread handleConfigurationChanged hook skipped: owner="
                        + ownerTag + ", error=" + throwable.getClass().getSimpleName()
                        + ", params=" + params.length);
            }
        }
        return installed;
    }

    private static Method resolveHandleBindApplication(Class<?> activityThreadClass)
            throws ReflectiveOperationException {
        for (Method method : activityThreadClass.getDeclaredMethods()) {
            if (!"handleBindApplication".equals(method.getName())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1) {
                continue;
            }
            if (params[0].getName().endsWith("ActivityThread$AppBindData")) {
                return method;
            }
        }
        throw new NoSuchMethodException("handleBindApplication(ActivityThread$AppBindData) not found");
    }

    private static Configuration readConfig(Object bindData) {
        try {
            Field configField = bindData.getClass().getDeclaredField("config");
            configField.setAccessible(true);
            Object value = configField.get(bindData);
            return value instanceof Configuration ? (Configuration) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void logIfChanged(String key, String message) {
        String previous = LAST_MESSAGES.put(key, message);
        if (!message.equals(previous)) {
            DpisLog.i(message);
        }
    }

    private static String buildFontLogKey(String packageName, String suffix) {
        String pkg = packageName == null ? "unknown" : packageName;
        return pkg + ":" + FONT_LOG_KEY_PREFIX + ":" + suffix;
    }

    private static void bridgeLog(HookBackend xposed, String message) {
        if (xposed == null || (!BuildConfig.DEBUG && !DpisLog.isLoggingEnabled())) {
            return;
        }
        try {
            xposed.log(android.util.Log.INFO, DpisLog.TAG, BRIDGE_LOG_PREFIX + message);
        } catch (Throwable ignored) {
            // Bridge evidence must not affect target app behavior.
        }
    }
}
