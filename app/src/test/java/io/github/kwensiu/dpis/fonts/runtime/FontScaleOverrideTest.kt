package io.github.kwensiu.dpis.fonts.runtime

import android.util.TypedValue
import io.github.kwensiu.dpis.FakePrefs
import io.github.kwensiu.dpis.config.DpisConfigStore
import io.github.kwensiu.dpis.fonts.hookdomain.Registry
import org.junit.Assert.assertEquals
import io.github.kwensiu.dpis.runtime.font.FontScaleOverride
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FontScaleOverrideTest {
    @Test
    fun resolveFallsBackToOriginalWhenTargetMissing() {
        val store = DpisConfigStore(FakePrefs())

        val result = FontScaleOverride.resolve(store, "com.max.xiaoheihe", 1.25f)

        assertEquals(1.25f, result.original, 0.0001f)
        assertEquals(1.25f, result.effective, 0.0001f)
        assertFalse(result.changed)
    }

    @Test
    fun resolveAppliesTargetPercentWhenConfigured() {
        val prefs = FakePrefs()
        prefs.edit().putInt("font.com.max.xiaoheihe.scale_percent", 150).commit()
        val store = DpisConfigStore(prefs).apply { setSystemServerHooksEnabled(true) }

        val result = FontScaleOverride.resolve(store, "com.max.xiaoheihe", 1.0f)

        assertEquals(150, result.targetPercent)
        assertEquals(1.5f, result.effective, 0.0001f)
        assertTrue(result.changed)
    }

    @Test
    fun resolveAppliesFieldRewritePercentForResourcesFontDomain() {
        val store = DpisConfigStore(FakePrefs()).apply {
            setSystemServerHooksEnabled(true)
            setTargetFontScalePercent("com.example.flutterapp", 300)
            setTargetFontApplyMode("com.example.flutterapp", FontApplyMode.FIELD_REWRITE)
        }

        val result = FontScaleOverride.resolve(store, "com.example.flutterapp", 1.0f)

        assertEquals(300, result.targetPercent)
        assertEquals(3.0f, result.effective, 0.0001f)
        assertTrue(result.changed)
    }

    @Test
    fun resolveSkipsEmulationWhenSystemHookOff() {
        val store = DpisConfigStore(FakePrefs()).apply {
            setSystemServerHooksEnabled(false)
            setTargetFontScalePercent("com.max.xiaoheihe", 150)
            setTargetFontApplyMode("com.max.xiaoheihe", FontApplyMode.SYSTEM_EMULATION)
        }

        val result = FontScaleOverride.resolve(store, "com.max.xiaoheihe", 1.0f)

        assertEquals(1.0f, result.effective, 0.0001f)
        assertFalse(result.changed)
    }

    @Test
    fun resolveDomainScalePercentRequiresEnabledCustomDomainAndValidValue() {
        val pkg = "com.max.xiaoheihe"
        val store = DpisConfigStore(FakePrefs()).apply {
            setPackageFontHookDomainsRaw(
                pkg,
                "resources_font=150,webview_text_zoom=200,textview_sp_rewrite=400",
            )
        }

        assertEquals(
            150,
            FontScaleOverride.resolveDomainScalePercent(store, pkg, Registry.ID_RESOURCES_FONT),
        )
        assertEquals(
            200,
            FontScaleOverride.resolveDomainScalePercent(store, pkg, Registry.ID_WEBVIEW_TEXT_ZOOM),
        )
        assertNull(
            FontScaleOverride.resolveDomainScalePercent(
                store,
                pkg,
                Registry.ID_TEXTVIEW_SP_REWRITE,
            ),
        )
        assertNull(
            FontScaleOverride.resolveDomainScalePercent(
                store,
                pkg,
                Registry.ID_PAINT_TEXT_SIZE_FALLBACK,
            ),
        )
        assertNull(
            FontScaleOverride.resolveDomainScalePercent(
                store,
                "com.example.other",
                Registry.ID_RESOURCES_FONT,
            ),
        )
        assertNull(FontScaleOverride.resolveDomainScalePercent(null, pkg, Registry.ID_RESOURCES_FONT))
    }

    @Test
    fun resolveUsesResourcesFontDomainScaleInsteadOfGlobal() {
        val pkg = "com.max.xiaoheihe"
        val store = DpisConfigStore(FakePrefs()).apply {
            setSystemServerHooksEnabled(true)
            setTargetFontScalePercent(pkg, 130)
            setTargetFontApplyMode(pkg, FontApplyMode.FIELD_REWRITE)
            setPackageFontHookDomainsRaw(pkg, "resources_font=150,webview_text_zoom=200")
        }

        val result = FontScaleOverride.resolve(store, pkg, 1.0f)

        assertEquals(150, result.targetPercent)
        assertEquals(1.5f, result.effective, 0.0001f)
        assertTrue(result.changed)
    }

    @Test
    fun resolveActiveDomainTargetPercentFollowsGlobalActivationAndDomainOverride() {
        val pkg = "com.max.xiaoheihe"
        val store = DpisConfigStore(FakePrefs()).apply {
            setSystemServerHooksEnabled(true)
            setTargetFontScalePercent(pkg, 130)
            setTargetFontApplyMode(pkg, FontApplyMode.FIELD_REWRITE)
            setPackageFontHookDomainsRaw(pkg, "webview_text_zoom=200")
        }

        assertEquals(
            130,
            FontScaleOverride.resolveActiveDomainTargetPercent(
                store,
                pkg,
                Registry.ID_RESOURCES_FONT,
            ),
        )
        assertEquals(
            200,
            FontScaleOverride.resolveActiveDomainTargetPercent(
                store,
                pkg,
                Registry.ID_WEBVIEW_TEXT_ZOOM,
            ),
        )
        assertEquals(1.3f, FontScaleOverride.targetFactorForResources(store, pkg), 0.0001f)

        val offPrefs = FakePrefs()
        offPrefs.edit()
            .putInt("font.$pkg.scale_percent", 130)
            .putString("package_config.$pkg.font.mode", FontApplyMode.OFF)
            .putString("font.$pkg.hook_domains", "webview_text_zoom=200")
            .commit()
        val offStore = DpisConfigStore(offPrefs)

        assertNull(
            FontScaleOverride.resolveActiveDomainTargetPercent(
                offStore,
                pkg,
                Registry.ID_WEBVIEW_TEXT_ZOOM,
            ),
        )
        assertEquals(0f, FontScaleOverride.targetFactorForResources(offStore, pkg), 0.0001f)

        store.clearTargetFontScalePercent(pkg)
        assertNull(
            FontScaleOverride.resolveActiveDomainTargetPercent(
                store,
                pkg,
                Registry.ID_WEBVIEW_TEXT_ZOOM,
            ),
        )
        assertEquals(0f, FontScaleOverride.targetFactorForResources(store, pkg), 0.0001f)
    }

    @Test
    fun identifiesUnitsThatNeedForceScaling() {
        assertTrue(FontScaleOverride.shouldForceTextUnit(TypedValue.COMPLEX_UNIT_PX))
        assertTrue(FontScaleOverride.shouldForceTextUnit(TypedValue.COMPLEX_UNIT_DIP))
        assertFalse(FontScaleOverride.shouldForceTextUnit(TypedValue.COMPLEX_UNIT_SP))
    }
}
