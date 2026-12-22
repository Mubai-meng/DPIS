package io.github.kwensiu.dpis.runtime.probe

import java.lang.reflect.Method

/**
 * Cached reflective access to `android.os.SystemProperties`.
 *
 * Every DPIS bridge reads debug/override properties through reflection because
 * the class is hidden from the SDK. Resolving it with `Class.forName` plus
 * `getDeclaredMethod` on each call costs a class-loader lookup and a signature
 * scan, and those reads sit on paths that run per configuration change, per
 * applied override and per capture gate check. The `Method` handles are
 * immutable once resolved, so they are resolved exactly once per process.
 *
 * Resolution failure is cached too: a process that cannot see the hidden API
 * will never see it later, so repeating the failed lookup would only burn time.
 */
object SystemPropertyAccess {
    private const val CLASS_NAME = "android.os.SystemProperties"

    private val getMethod: Method? by lazy { resolve("get") }
    private val setMethod: Method? by lazy { resolve("set") }

    /**
     * Reads [key], returning [fallback] when the property is missing or when
     * the hidden API is unreachable. The value is returned untrimmed so callers
     * keep control of whitespace handling.
     */
    @JvmStatic
    fun read(key: String?, fallback: String?): String? {
        val method = getMethod ?: return fallback
        return try {
            val value = method.invoke(null, key, fallback)
            if (value is String) value else fallback
        } catch (_: Throwable) {
            fallback
        }
    }

    /** Reads [key] with an empty fallback. */
    @JvmStatic
    fun read(key: String?): String = read(key, "") ?: ""

    /**
     * Writes [value] to [key]. Returns `false` when the hidden API is
     * unreachable or the write is rejected, which is the normal outcome in
     * ordinary app processes.
     */
    @JvmStatic
    fun write(key: String?, value: String?): Boolean {
        val method = setMethod ?: return false
        return try {
            method.invoke(null, key, value)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolve(methodName: String): Method? = try {
        val systemProperties = Class.forName(CLASS_NAME)
        val method = systemProperties.getDeclaredMethod(
            methodName,
            String::class.java,
            String::class.java,
        )
        try {
            // LSPosed hosts may already expose the method. Hidden-API
            // enforcement is best-effort, so a refusal is not fatal.
            method.isAccessible = true
        } catch (_: RuntimeException) {
            // Keep the invocation attempt.
        }
        method
    } catch (_: Throwable) {
        null
    }
}
