package io.github.kwensiu.dpis.runtime.font

import io.github.kwensiu.dpis.fonts.runtime.FontApplyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemFontValueSyncTest {
    @Test
    fun resolvesTargetForSystemEmulation() {
        val factor = SystemFontValueSync.resolveTargetFactor(
            FontApplyMode.SYSTEM_EMULATION,
            130,
            true,
        )

        assertEquals(1.3f, requireNotNull(factor), 0.0001f)
    }

    @Test
    fun skipsCompatMode() {
        assertNull(
            SystemFontValueSync.resolveTargetFactor(FontApplyMode.FIELD_REWRITE, 130, true),
        )
    }

    @Test
    fun skipsWhenSystemServerHooksAreDisabled() {
        assertNull(
            SystemFontValueSync.resolveTargetFactor(FontApplyMode.SYSTEM_EMULATION, 130, false),
        )
    }

    @Test
    fun treatsHundredPercentAsARealTarget() {
        // 100% is not a no-op: it is a target that may differ from the system base, and the
        // framework copies already follow it.
        val factor = SystemFontValueSync.resolveTargetFactor(
            FontApplyMode.SYSTEM_EMULATION,
            100,
            true,
        )

        assertEquals(1.0f, requireNotNull(factor), 0.0001f)
    }

    @Test
    fun matchesOnlyTheFontScaleKey() {
        assertTrue(SystemFontValueSync.isFontScaleKey("font_scale"))
        assertFalse(SystemFontValueSync.isFontScaleKey("font_weight"))
        assertFalse(SystemFontValueSync.isFontScaleKey(null))
    }

    @Test
    fun formatsTheValueAsASettingsString() {
        assertEquals("1.3", SystemFontValueSync.formatValue(1.3f))
    }
}
