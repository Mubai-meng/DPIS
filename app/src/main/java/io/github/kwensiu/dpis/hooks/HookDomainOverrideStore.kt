package io.github.kwensiu.dpis.hooks

import io.github.kwensiu.dpis.config.DpisConfigStore
import io.github.kwensiu.dpis.fonts.hookdomain.Registry

class HookDomainOverrideStore(
    private val configStore: DpisConfigStore?,
) {
    fun read(packageName: String?): HookDomainOverride {
        if (configStore == null || packageName.isNullOrBlank()) return HookDomainOverride.automatic()
        return fromRaw(configStore.getPackageFontHookDomainsRaw(packageName))
    }

    fun save(
        packageName: String?,
        enabledKnownDomains: Set<String>?,
        unknownDomains: Set<String>?,
        domainScalePercents: Map<String, Int>? = null,
    ): Boolean {
        if (configStore == null || packageName.isNullOrBlank()) return false
        val raw = formatCsv(
            Registry.orderedCustomizableSubset(enabledKnownDomains.orEmpty()),
            unknownDomains,
            domainScalePercents,
        )
        return configStore.setPackageFontHookDomainsRaw(packageName, raw)
    }

    fun saveCustomIfDifferentFromAutomatic(
        packageName: String?,
        enabledKnownDomains: Set<String>?,
        automaticKnownDomains: Set<String>?,
        unknownDomains: Set<String>?,
        domainScalePercents: Map<String, Int>? = null,
    ): Boolean {
        val raw = rawValueForSelection(
            enabledKnownDomains,
            automaticKnownDomains,
            unknownDomains,
            domainScalePercents,
        )
        return if (raw == null) restoreRecommended(packageName) else save(
            packageName,
            enabledKnownDomains,
            unknownDomains,
            domainScalePercents,
        )
    }

    fun restoreRecommended(packageName: String?): Boolean {
        if (configStore == null || packageName.isNullOrBlank()) return false
        // Recommended clears only the compat hook-chain override; system-mode routes are separate.
        return configStore.clearPackageFontHookDomainsRaw(packageName)
    }

    companion object {
        @JvmStatic
        fun fromRaw(raw: String?): HookDomainOverride {
            if (raw == null) return HookDomainOverride.automatic()
            val known = LinkedHashSet<String>()
            val unknown = LinkedHashSet<String>()
            val scales = LinkedHashMap<String, Int>()
            parseCsv(raw, known, unknown, scales)
            val orderedKnown = Registry.orderedCustomizableSubset(known)
            val orderedScales = LinkedHashMap<String, Int>()
            Registry.orderedCustomizableSubset(scales.keys).forEach { id ->
                if (orderedKnown.contains(id)) {
                    orderedScales[id] = scales.getValue(id)
                }
            }
            return HookDomainOverride(
                true,
                orderedKnown,
                unknown,
                orderedScales,
            )
        }

        @JvmStatic
        @JvmOverloads
        fun rawValueForSelection(
            enabledKnownDomains: Set<String>?,
            automaticKnownDomains: Set<String>?,
            unknownDomains: Set<String>?,
            domainScalePercents: Map<String, Int>? = null,
        ): String? {
            val normalized = normalizedCustomizableDomains(enabledKnownDomains)
            val normalizedScales = normalizedScalePercents(normalized, domainScalePercents)
            return if (selectionMatchesAutomatic(
                    normalized,
                    automaticKnownDomains,
                    unknownDomains
                ) && normalizedScales.isEmpty()
            ) {
                null
            } else {
                formatCsv(normalized, unknownDomains, normalizedScales)
            }
        }

        @JvmStatic
        fun automaticIfSelectionMatchesAutomatic(
            override: HookDomainOverride?,
            automaticKnownDomains: Set<String>?,
        ): HookDomainOverride {
            if (override == null || !override.customPathEnabled) {
                return override ?: HookDomainOverride.automatic()
            }
            return if (selectionMatchesAutomatic(
                    override.enabledKnownDomains,
                    automaticKnownDomains,
                    override.unknownDomains,
                ) && override.domainScalePercents.isEmpty()
            ) HookDomainOverride.automatic() else override
        }

        @JvmStatic
        @JvmOverloads
        fun formatCsv(
            enabledKnownDomains: Set<String>?,
            unknownDomains: Set<String>?,
            domainScalePercents: Map<String, Int>? = null,
        ): String {
            val ordered = LinkedHashSet(
                Registry.orderedCustomizableSubset(enabledKnownDomains.orEmpty()),
            )
            val scales = normalizedScalePercents(ordered, domainScalePercents)
            val tokens = ArrayList<String>(ordered.size + unknownDomains.orEmpty().size)
            ordered.forEach { id ->
                val percent = scales[id]
                tokens.add(if (percent == null) id else "$id=$percent")
            }
            unknownDomains.orEmpty().forEach { unknown ->
                val token = unknown.trim()
                if (token.isEmpty()) return@forEach
                val baseId = token.substringBefore('=')
                if (!Registry.isKnown(baseId)) tokens.add(token)
            }
            return tokens.joinToString(",")
        }

        private fun selectionMatchesAutomatic(
            enabledKnownDomains: Set<String>?,
            automaticKnownDomains: Set<String>?,
            unknownDomains: Set<String>?,
        ): Boolean = normalizedCustomizableDomains(enabledKnownDomains) ==
                normalizedCustomizableDomains(automaticKnownDomains) && unknownDomains.orEmpty()
            .isEmpty()

        private fun normalizedCustomizableDomains(domains: Set<String>?): LinkedHashSet<String> =
            LinkedHashSet(Registry.orderedCustomizableSubset(domains.orEmpty()))

        private fun normalizedScalePercents(
            enabledKnownDomains: Set<String>,
            domainScalePercents: Map<String, Int>?,
        ): LinkedHashMap<String, Int> {
            val normalized = LinkedHashMap<String, Int>()
            Registry.orderedCustomizableSubset(enabledKnownDomains).forEach { id ->
                val percent = domainScalePercents?.get(id)
                if (percent != null && Registry.isDomainScalePercentValid(percent)) {
                    normalized[id] = percent
                }
            }
            return normalized
        }

        private fun parseCsv(
            raw: String,
            known: MutableSet<String>,
            unknown: MutableSet<String>,
            scales: MutableMap<String, Int>,
        ) {
            raw.split(',').forEach { part ->
                val token = part.trim()
                if (token.isEmpty()) return@forEach
                val separator = token.indexOf('=')
                val id = if (separator >= 0) token.substring(0, separator).trim() else token
                if (Registry.isKnown(id)) {
                    known.add(id)
                    if (separator >= 0) {
                        val percent = token.substring(separator + 1).trim().toIntOrNull()
                        if (percent != null && Registry.isDomainScalePercentValid(percent)) {
                            scales[id] = percent
                        }
                    }
                } else {
                    unknown.add(token)
                }
            }
        }
    }
}
