package io.github.kwensiu.dpis.viewport.window

/**
 * Optional ColorOS task evidence. All dependencies are resolved reflectively so the common
 * runtime remains usable on AOSP and other vendor frameworks.
 *
 * ColorOS 17 no longer ships `com.android.systemui.shared.recents.utilities.TaskUtils`
 * (verified against `系统界面_17.99.02.apk`, where `com/android/systemui/shared/recents/utilities/`
 * only contains `PreviewPositionHelper`, `Utilities` and `ViewRippler`), so the previous
 * reflection-based "flexible floating window" probe is gone. `TaskInfo#getWindowingMode()` is a
 * stable platform API and already carries the vendor values 100 / 101 / 120.
 */
object ColorOsWindowScopeDetector : WindowScopeDetector {
    override fun detect(input: WindowScopeInput): WindowScopeDecision? {
        val taskInfo = input.taskInfo ?: return null
        val windowingMode = readTaskWindowingMode(taskInfo) ?: return null
        if (!WindowingMode.isWindowed(windowingMode)) {
            return null
        }
        return WindowScopeDecision(
            kind = WindowScopeKind.WINDOW,
            evidence = WindowingMode.evidenceFor(windowingMode),
            mode = WindowingMode.classify(windowingMode),
        )
    }

    private fun readTaskWindowingMode(taskInfo: Any): Int? {
        val direct = readInt(taskInfo, "getWindowingMode")
        if (direct != null) return direct
        val config = readObject(taskInfo, "getConfiguration") ?: return null
        val windowConfiguration = readObject(config, "getWindowConfiguration") ?: return null
        return readInt(windowConfiguration, "getWindowingMode")
    }

    private fun readObject(target: Any, methodName: String): Any? = runCatching {
        target.javaClass.getDeclaredMethod(methodName).also { it.isAccessible = true }
            .invoke(target)
    }.getOrNull()

    private fun readInt(target: Any, methodName: String): Int? =
        readObject(target, methodName) as? Int
}
