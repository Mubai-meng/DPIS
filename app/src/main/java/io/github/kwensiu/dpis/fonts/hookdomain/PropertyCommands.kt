package io.github.kwensiu.dpis.fonts.hookdomain

/** Builds shell commands that publish per-package font hook-domain overrides. */
internal object PropertyCommands {
    @JvmStatic
    @JvmOverloads
    fun buildPublish(
        packageName: String,
        enabledKnownDomains: Set<String>,
        userId: Int,
        domainScalePercents: Map<String, Int>? = null,
    ): String {
        val value =
            PropertyBridge.encodeOverrideValue(packageName, enabledKnownDomains, domainScalePercents)
        return buildSetCommand(
            PropertyBridge.propertyNameForPackage(packageName, userId),
            value
        ) +
                "; " + buildBestEffortSetCommand(
            PropertyBridge.persistentPropertyNameForPackage(
                packageName, userId
            ), value
        )
    }

    @JvmStatic
    fun buildClear(packageName: String, userId: Int): String =
        buildSetCommand(
            PropertyBridge.propertyNameForPackage(packageName, userId),
            "0"
        ) +
                "; " + buildBestEffortSetCommand(
            PropertyBridge.persistentPropertyNameForPackage(
                packageName, userId
            ), "0"
        )

    private fun buildSetCommand(property: String, value: String) =
        "setprop ${shellQuote(property)} ${shellQuote(value)}"

    private fun buildBestEffortSetCommand(property: String, value: String) =
        "${buildSetCommand(property, value)} || true"

    private fun shellQuote(value: String): String =
        if (value.isEmpty()) "''" else "'${value.replace("'", "'\\''")}'"
}
