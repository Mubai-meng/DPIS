package io.github.kwensiu.dpis.viewport

import android.annotation.SuppressLint
import android.os.Process
import io.github.kwensiu.dpis.runtime.probe.SystemPropertyAccess

object ViewportPropertyBridge {
    private const val PROPERTY_PREFIX = "debug.dpis.vp."
    private const val TARGET_TYPE_PROPERTY_PREFIX = "debug.dpis.vptype."
    private const val SCALE_PROPERTY_PREFIX = "debug.dpis.vpscale."

    // legacy needs the requested value even for field_rewrite, while vp.* must
    // stay 0 unless system emulation is active.
    private const val COMPAT_CONFIG_PROPERTY_PREFIX = "debug.dpis.vpcfg."
    private const val COMPAT_MODE_PROPERTY_PREFIX = "debug.dpis.vpmode."
    private const val PERSIST_PROPERTY_PREFIX = "persist.debug.dpis.vp."
    private const val PERSIST_TARGET_TYPE_PROPERTY_PREFIX = "persist.debug.dpis.vptype."
    private const val PERSIST_SCALE_PROPERTY_PREFIX = "persist.debug.dpis.vpscale."
    private const val PERSIST_COMPAT_CONFIG_PROPERTY_PREFIX = "persist.debug.dpis.vpcfg."
    private const val PERSIST_COMPAT_MODE_PROPERTY_PREFIX = "persist.debug.dpis.vpmode."
    private const val HASH_HEX_LENGTH = 8
    private const val HASH_ZERO_PADDING = "00000000"

    @JvmStatic
    fun propertyNameForPackage(packageName: String, userId: Int = currentUserId()) =
        PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun compatConfigPropertyNameForPackage(
        packageName: String,
        userId: Int = currentUserId(),
    ) = COMPAT_CONFIG_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun targetTypePropertyNameForPackage(
        packageName: String,
        userId: Int = currentUserId(),
    ) = TARGET_TYPE_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun scalePropertyNameForPackage(packageName: String, userId: Int = currentUserId()) =
        SCALE_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun compatModePropertyNameForPackage(
        packageName: String,
        userId: Int = currentUserId(),
    ) = COMPAT_MODE_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun persistentPropertyNameForPackage(packageName: String, userId: Int = currentUserId()) =
        PERSIST_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun persistentCompatConfigPropertyNameForPackage(
        packageName: String,
        userId: Int = currentUserId(),
    ) = PERSIST_COMPAT_CONFIG_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun persistentTargetTypePropertyNameForPackage(
        packageName: String,
        userId: Int = currentUserId(),
    ) = PERSIST_TARGET_TYPE_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun persistentScalePropertyNameForPackage(
        packageName: String,
        userId: Int = currentUserId(),
    ) = PERSIST_SCALE_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun persistentCompatModePropertyNameForPackage(
        packageName: String,
        userId: Int = currentUserId(),
    ) = PERSIST_COMPAT_MODE_PROPERTY_PREFIX + hash(packageName, userId)

    @JvmStatic
    fun readTargetWidthDp(packageName: String?, userId: Int = currentUserId()): Int? =
        packageName?.takeIf { it.isNotEmpty() }?.let {
            readOverrideValue(
                propertyNameForPackage(it, userId),
                persistentPropertyNameForPackage(it, userId),
            )
        }

    @JvmStatic
    fun readCompatConfigWidthDp(packageName: String?, userId: Int = currentUserId()): Int? =
        packageName?.takeIf { it.isNotEmpty() }?.let {
            readOverrideValue(
                compatConfigPropertyNameForPackage(it, userId),
                persistentCompatConfigPropertyNameForPackage(it, userId),
            )
        }

    @JvmStatic
    fun readTargetSpec(packageName: String?, userId: Int = currentUserId()): ViewportTargetSpec {
        if (packageName.isNullOrEmpty()) return ViewportTargetSpec.off()
        val type = readPropertyWithPersistentFallback(
            targetTypePropertyNameForPackage(packageName, userId),
            persistentTargetTypePropertyNameForPackage(packageName, userId),
        )
        val widthDp = readTargetWidthDp(packageName, userId)
        val compatConfigWidthDp = readCompatConfigWidthDp(packageName, userId)
        val scale = readOverrideValue(
            scalePropertyNameForPackage(packageName, userId),
            persistentScalePropertyNameForPackage(packageName, userId),
        )
        return ViewportPropertyProjection.decode(
            widthDp,
            type,
            scale,
            compatConfigWidthDp,
            null
        ).targetSpec
    }

    @JvmStatic
    fun readCompatMode(packageName: String?, userId: Int = currentUserId()): String =
        if (packageName.isNullOrEmpty()) ViewportApplyMode.OFF else ViewportApplyMode.normalize(
            readPropertyWithPersistentFallback(
                compatModePropertyNameForPackage(packageName, userId),
                persistentCompatModePropertyNameForPackage(packageName, userId),
            ),
        )

    @JvmStatic
    fun parseOverrideValueForTest(value: String?) = parseOverrideValue(value)

    private fun parseOverrideValue(value: String?): Int? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it >= 0 }

    private fun readOverrideValue(propertyName: String, persistentPropertyName: String) =
        parseOverrideValue(readPropertyWithPersistentFallback(propertyName, persistentPropertyName))

    private fun readPropertyWithPersistentFallback(
        propertyName: String,
        persistentPropertyName: String
    ) = readSystemProperty(propertyName).takeIf { it.trim().isNotEmpty() } ?: readSystemProperty(
        persistentPropertyName
    )

    // Resolved once per process by SystemPropertyAccess. This bridge is read on
    // every configuration query, so re-resolving the hidden API here would add
    // a class-loader lookup and a signature scan to each read.
    private fun readSystemProperty(key: String): String = SystemPropertyAccess.read(key)

    @JvmStatic
    fun readTargetSpecForTest(
        packageName: String,
        userId: Int,
        reader: (String) -> String?,
    ): ViewportTargetSpec {
        val names = propertyNamesForPackage(packageName, userId)
        return ViewportPropertyProjection.decode(
            parseOverrideValue(reader(names.targetWidth)),
            reader(names.targetType),
            parseOverrideValue(reader(names.scale)),
            parseOverrideValue(reader(names.compatConfigWidth)),
            reader(names.compatMode),
        ).targetSpec
    }

    private data class PropertyNames(
        val targetWidth: String,
        val targetType: String,
        val scale: String,
        val compatConfigWidth: String,
        val compatMode: String,
    )

    private fun propertyNamesForPackage(packageName: String, userId: Int) = PropertyNames(
        propertyNameForPackage(packageName, userId),
        targetTypePropertyNameForPackage(packageName, userId),
        scalePropertyNameForPackage(packageName, userId),
        compatConfigPropertyNameForPackage(packageName, userId),
        compatModePropertyNameForPackage(packageName, userId),
    )

    private fun currentUserId(): Int = runCatching {
        Process.myUid() / PER_USER_RANGE
    }.getOrDefault(0)

    /**
     * Zero-padded eight-digit lowercase hex. Byte-identical to
     * `String.format(Locale.US, "%08x", value)` — [Integer.toHexString] already
     * prints the unsigned 32-bit pattern — but without allocating a Formatter.
     * [readTargetSpec] calls this four times per resolution, and that resolution
     * runs on every Resources configuration read.
     */
    private fun hash(packageName: String, userId: Int): String {
        val hex = Integer.toHexString(packageName.hashCode())
        val padded = if (hex.length >= HASH_HEX_LENGTH) {
            hex
        } else {
            HASH_ZERO_PADDING.substring(hex.length) + hex
        }
        return "$userId." + padded
    }

    private const val PER_USER_RANGE = 100000
}
