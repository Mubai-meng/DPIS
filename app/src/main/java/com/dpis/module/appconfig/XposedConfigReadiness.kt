package com.dpis.module.appconfig

object XposedConfigReadiness {
    const val MODERN_FLAVOR = "modern"

    @JvmStatic
    fun isReady(
        flavor: String?,
        modernRemotePreferencesAvailable: Boolean,
    ): Boolean = flavor == MODERN_FLAVOR && modernRemotePreferencesAvailable
}
