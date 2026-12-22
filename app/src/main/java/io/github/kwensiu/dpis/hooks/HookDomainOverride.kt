package io.github.kwensiu.dpis.hooks

import java.util.Collections

class HookDomainOverride @JvmOverloads constructor(
    @JvmField val customPathEnabled: Boolean,
    enabledKnownDomains: Set<String>?,
    unknownDomains: Set<String>?,
    domainScalePercents: Map<String, Int>? = null,
) {
    @JvmField
    val enabledKnownDomains: Set<String> =
        Collections.unmodifiableSet(LinkedHashSet(enabledKnownDomains.orEmpty()))

    @JvmField
    val unknownDomains: Set<String> =
        Collections.unmodifiableSet(LinkedHashSet(unknownDomains.orEmpty()))

    /** Per-domain font scale percentages; absent entries follow the app font scale. */
    @JvmField
    val domainScalePercents: Map<String, Int> =
        Collections.unmodifiableMap(LinkedHashMap(domainScalePercents.orEmpty()))

    companion object {
        @JvmStatic
        fun automatic(): HookDomainOverride = HookDomainOverride(false, emptySet(), emptySet())
    }
}
