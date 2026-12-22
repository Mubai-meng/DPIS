package io.github.kwensiu.dpis.config

import io.github.kwensiu.dpis.FakePrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsValueSyncConfigTest {
    private val packageName = "com.example.app"

    @Test
    fun defaultsToEnabledForExistingPackages() {
        val store = DpisConfigStore(FakePrefs())

        assertTrue(store.isSettingsValueSyncEnabled(packageName))
    }

    @Test
    fun disablingPersistsTheDisabledDecisionToBothKeys() {
        val prefs = FakePrefs()
        val store = DpisConfigStore(prefs)

        assertTrue(store.setSettingsValueSyncEnabled(packageName, false))

        assertFalse(store.isSettingsValueSyncEnabled(packageName))
        assertFalse(prefs.getBoolean("font.$packageName.settings_value_sync", true))
        assertFalse(
            prefs.getBoolean("package_config.$packageName.font.settings_value_sync", true),
        )
    }

    @Test
    fun enablingRemovesThePersistedDecision() {
        val prefs = FakePrefs()
        val store = DpisConfigStore(prefs)
        store.setSettingsValueSyncEnabled(packageName, false)

        assertTrue(store.setSettingsValueSyncEnabled(packageName, true))

        assertTrue(store.isSettingsValueSyncEnabled(packageName))
        assertFalse(prefs.contains("font.$packageName.settings_value_sync"))
        assertFalse(prefs.contains("package_config.$packageName.font.settings_value_sync"))
    }

    @Test
    fun clearingPackageConfigRestoresTheDefault() {
        val prefs = FakePrefs()
        val store = DpisConfigStore(prefs)
        store.setTargetFontScalePercent(packageName, 130)
        store.setSettingsValueSyncEnabled(packageName, false)

        assertTrue(store.clearTargetPackageConfig(packageName))

        assertTrue(store.isSettingsValueSyncEnabled(packageName))
    }
}
