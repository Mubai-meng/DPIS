package io.github.kwensiu.dpis.fonts.hookdomain

import io.github.kwensiu.dpis.fonts.hookdomain.Presentation
import io.github.kwensiu.dpis.fonts.hookdomain.Registry
import io.github.kwensiu.dpis.hooks.HookDomainOverrideStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresentationTest {
    @Test
    fun automaticDomainsRawDisplaysAsAutomatic() {
        val raw = HookDomainOverrideStore.formatCsv(
            Registry.automaticCustomizableDomains(),
            emptySet(),
        )

        val presentation = Presentation.forAutomaticDomainsRaw(raw)

        assertTrue(presentation.displaysAsAutomatic())
        assertNull(presentation.normalizedRawOrNull())
    }

    @Test
    fun unknownDomainsKeepCustomPresentation() {
        val raw = "removed_domain," + HookDomainOverrideStore.formatCsv(
            Registry.automaticCustomizableDomains(),
            emptySet(),
        )

        val presentation = Presentation.forAutomaticDomainsRaw(raw)

        assertFalse(presentation.displaysAsAutomatic())
        assertEquals(
            HookDomainOverrideStore.formatCsv(
                Registry.automaticCustomizableDomains(),
                linkedSetOf("removed_domain"),
            ),
            presentation.normalizedRawOrNull(),
        )
    }

    @Test
    fun perDomainScaleKeepsCustomPresentationAndNormalizesOrder() {
        val automatic = Registry.automaticCustomizableDomains()
        val automaticWithScale = HookDomainOverrideStore.formatCsv(
            automatic,
            emptySet(),
            mapOf(Registry.ID_WEBVIEW_TEXT_ZOOM to 180),
        )

        val automaticScalePresentation = Presentation.forAutomaticDomainsRaw(automaticWithScale)
        val reordered = Presentation.forAutomaticDomainsRaw(
            "webview_text_zoom=200,resources_font=150,removed_domain=90"
        )

        assertFalse(automaticScalePresentation.displaysAsAutomatic())
        assertEquals(automaticWithScale, automaticScalePresentation.normalizedRawOrNull())
        assertFalse(reordered.displaysAsAutomatic())
        assertEquals(
            "resources_font=150,webview_text_zoom=200,removed_domain=90",
            reordered.normalizedRawOrNull(),
        )
    }

    @Test
    fun emptyRawRemainsExplicitCustomOptOut() {
        val presentation = Presentation.forAutomaticDomainsRaw("")

        assertFalse(presentation.displaysAsAutomatic())
        assertEquals("", presentation.normalizedRawOrNull())
    }
}
