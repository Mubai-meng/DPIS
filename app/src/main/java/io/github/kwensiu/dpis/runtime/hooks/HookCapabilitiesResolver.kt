package io.github.kwensiu.dpis.runtime.hooks

object HookCapabilitiesResolver {
    const val API_102 = 102
    private val unavailable = NonReloadableHookCapabilities(0)

    @JvmStatic
    fun fromBackend(xposed: HookBackend?): HookCapabilities {
        val version = xposed?.apiVersion ?: return unavailable
        return when {
            version >= API_102 -> ModernApi102Capabilities
            else -> error("Unsupported Hook API version: $version; Modern requires API 102")
        }
    }
}
