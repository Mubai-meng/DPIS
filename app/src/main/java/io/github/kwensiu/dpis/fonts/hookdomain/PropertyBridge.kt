package io.github.kwensiu.dpis.fonts.hookdomain

import io.github.kwensiu.dpis.hooks.HookDomainOverride
import io.github.kwensiu.dpis.fonts.runtime.PropertyKeys
import java.lang.reflect.Method
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.Locale

object PropertyBridge {
    private const val VALUE_VERSION_PREFIX = "v2:"
    private const val VALUE_VERSION_WITH_SCALES_PREFIX = "v3:"
    private const val PACKAGE_CHECK_HEX_LENGTH = 12
    private const val SCALE_PAIR_SEPARATOR = ','
    private const val SCALE_KEY_VALUE_SEPARATOR = '='

    // Property names carry a stable package hash so global system properties do not expose names.
    @JvmStatic
    fun propertyNameForPackage(packageName: String, userId: Int): String =
        PropertyKeys.name(packageName, userId, "hookdomains")

    @JvmStatic
    fun persistentPropertyNameForPackage(packageName: String, userId: Int): String =
        PropertyKeys.name(packageName, userId, "hookdomains", true)

    @JvmStatic
    fun readOverride(
        packageName: String?,
        userId: Int,
        reader: (String) -> String = ::readSystemProperty,
    ): HookDomainOverride {
        if (packageName.isNullOrBlank()) {
            return HookDomainOverride.automatic()
        }
        val raw = readPropertyWithPersistentFallback(
            propertyNameForPackage(packageName, userId),
            persistentPropertyNameForPackage(packageName, userId),
            reader,
        )
        return parseOverrideValue(packageName, raw)
    }

    @JvmStatic
    fun parseOverrideValueForTest(raw: String?): HookDomainOverride = parseOverrideValue("", raw)

    @JvmStatic
    fun parseOverrideValueForTest(packageName: String?, raw: String?): HookDomainOverride =
        parseOverrideValue(packageName, raw)

    @JvmStatic
    @JvmOverloads
    fun encodeOverrideValue(
        packageName: String?,
        domains: Set<String>,
        domainScalePercents: Map<String, Int>? = null,
    ): String {
        val encoded = encodeMask(domains) + 1
        val scales = encodeScalePercents(domains, domainScalePercents)
        return if (scales.isEmpty()) {
            VALUE_VERSION_PREFIX + packageCheck(packageName) + ":" + encoded
        } else {
            VALUE_VERSION_WITH_SCALES_PREFIX + packageCheck(packageName) + ":" + encoded + ":" + scales
        }
    }

    @JvmStatic
    fun encodeMask(domains: Set<String>): Int {
        val ids = Registry.orderedCustomizableIdsList()
        val normalized = Registry.orderedCustomizableSubset(domains)
        var mask = 0
        ids.forEachIndexed { index, id ->
            if (normalized.contains(id)) {
                mask = mask or (1 shl index)
            }
        }
        return mask
    }

    @JvmStatic
    fun decodeMask(mask: Int): Set<String> {
        val domains = LinkedHashSet<String>()
        val ids = Registry.orderedCustomizableIdsList()
        ids.forEachIndexed { index, id ->
            if (mask and (1 shl index) != 0) {
                domains.add(id)
            }
        }
        return domains
    }

    private fun parseOverrideValue(packageName: String?, raw: String?): HookDomainOverride {
        if (raw.isNullOrBlank() || raw.trim() == "0") {
            return HookDomainOverride.automatic()
        }
        var normalized = raw.trim()
        if (normalized.startsWith(VALUE_VERSION_WITH_SCALES_PREFIX)) {
            return parseV3Value(packageName, normalized)
        }
        if (normalized.startsWith(VALUE_VERSION_PREFIX)) {
            normalized = parseVerifiedV2Value(packageName, normalized)
                ?: return HookDomainOverride.automatic()
        }
        val encoded = normalized.toIntOrNull()
            ?: return HookDomainOverride.automatic()
        if (encoded <= 0) {
            return HookDomainOverride.automatic()
        }
        return HookDomainOverride(true, decodeMask(encoded - 1), emptySet())
    }

    private fun parseV3Value(packageName: String?, raw: String): HookDomainOverride {
        val parts = raw.split(":", limit = 4)
        if (parts.size != 4 || parts[0] != "v3" || packageCheck(packageName) != parts[1]) {
            return HookDomainOverride.automatic()
        }
        val encoded = parts[2].toIntOrNull()
        if (encoded == null || encoded <= 0) {
            return HookDomainOverride.automatic()
        }
        val domains = decodeMask(encoded - 1)
        return HookDomainOverride(
            true,
            domains,
            emptySet(),
            decodeScalePercents(domains, parts[3]),
        )
    }

    private fun encodeScalePercents(
        domains: Set<String>,
        domainScalePercents: Map<String, Int>?,
    ): String {
        if (domainScalePercents.isNullOrEmpty()) return ""
        val ids = Registry.orderedCustomizableIdsList()
        val enabled = Registry.orderedCustomizableSubset(domains)
        val entries = ArrayList<String>()
        ids.forEachIndexed { index, id ->
            if (!enabled.contains(id)) return@forEachIndexed
            val percent = domainScalePercents[id]
            if (Registry.isDomainScalePercentValid(percent)) {
                entries.add("$index$SCALE_KEY_VALUE_SEPARATOR$percent")
            }
        }
        return entries.joinToString(SCALE_PAIR_SEPARATOR.toString())
    }

    private fun decodeScalePercents(
        domains: Set<String>,
        encoded: String,
    ): Map<String, Int> {
        if (encoded.isBlank()) return emptyMap()
        val ids = Registry.orderedCustomizableIdsList()
        val scales = LinkedHashMap<String, Int>()
        encoded.split(SCALE_PAIR_SEPARATOR).forEach { pair ->
            val separator = pair.indexOf(SCALE_KEY_VALUE_SEPARATOR)
            if (separator <= 0) return@forEach
            val index = pair.substring(0, separator).toIntOrNull() ?: return@forEach
            val percent = pair.substring(separator + 1).toIntOrNull() ?: return@forEach
            val id = ids.getOrNull(index) ?: return@forEach
            if (domains.contains(id) && Registry.isDomainScalePercentValid(percent)) {
                scales[id] = percent
            }
        }
        return scales
    }

    private fun parseVerifiedV2Value(packageName: String?, raw: String): String? {
        val parts = raw.split(":", limit = 3)
        if (parts.size != 3 || parts[0] != "v2" || packageCheck(packageName) != parts[1]) {
            return null
        }
        return parts[2]
    }

    private fun packageCheck(packageName: String?): String {
        val value = packageName.orEmpty()
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(value.toByteArray(StandardCharsets.UTF_8))
            val builder = StringBuilder(PACKAGE_CHECK_HEX_LENGTH)
            for (byte in bytes) {
                if (builder.length >= PACKAGE_CHECK_HEX_LENGTH) {
                    break
                }
                builder.append(String.format(Locale.US, "%02x", byte))
            }
            builder.substring(0, PACKAGE_CHECK_HEX_LENGTH)
        } catch (_: NoSuchAlgorithmException) {
            String.format(Locale.US, "%08x", value.hashCode())
        }
    }

    private fun readPropertyWithPersistentFallback(
        key: String,
        persistentKey: String,
        reader: (String) -> String,
    ): String {
        val value = reader(key)
        return if (value.isNotBlank()) value else reader(persistentKey)
    }

    @Suppress("PrivateApi", "DiscouragedPrivateApi")
    private fun readSystemProperty(key: String): String {
        // SystemProperties is hidden from regular app classpaths, so keep this boundary reflective.
        return try {
            val systemProperties = Class.forName("android.os.SystemProperties")
            val getMethod: Method = systemProperties.getDeclaredMethod(
                "get",
                String::class.java,
                String::class.java,
            )
            getMethod.invoke(null, key, "") as? String ?: ""
        } catch (_: Throwable) {
            ""
        }
    }
}
