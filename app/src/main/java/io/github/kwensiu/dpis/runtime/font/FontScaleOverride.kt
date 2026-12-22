package io.github.kwensiu.dpis.runtime.font

import android.content.res.Configuration
import android.util.DisplayMetrics
import android.util.TypedValue
import io.github.kwensiu.dpis.config.DpisConfigStore
import io.github.kwensiu.dpis.diagnostics.RuntimeHotPathEvents
import io.github.kwensiu.dpis.diagnostics.device.RuntimeTransport
import io.github.kwensiu.dpis.fonts.hookdomain.Registry
import io.github.kwensiu.dpis.hooks.FontRouteDecision
import io.github.kwensiu.dpis.hooks.HookDomainOverrideStore
import io.github.kwensiu.dpis.hooks.ProcessRuntimeSnapshotRegistry
import io.github.kwensiu.dpis.fonts.runtime.FontApplyMode
import io.github.kwensiu.dpis.viewport.DensityOverride
import io.github.kwensiu.dpis.viewport.EffectiveModeResolver
import kotlin.math.abs

object FontScaleOverride {
    const val EPSILON: Float = 0.0001f

    /** A configured app-process target, even when it equals the default scale (100%). */
    @JvmStatic
    fun resolveActiveAppTargetPercent(
        store: DpisConfigStore?,
        packageName: String,
    ): Int? {
        val percent = store?.getTargetFontScalePercent(packageName) ?: return null
        return percent.takeIf {
            it > 0 && store.isTargetDpisEnabled(packageName) &&
                FontApplyMode.isEnabled(
                    EffectiveModeResolver.resolveFontMode(
                        store.getTargetFontApplyMode(packageName),
                        store.isSystemServerHooksEnabled(),
                    ),
                )
        }
    }

    /**
     * A per-domain scale configured in the custom hook chain, or null to follow the
     * app font scale. Unknown/disabled domains and invalid values are ignored.
     */
    @JvmStatic
    fun resolveDomainScalePercent(
        store: DpisConfigStore?,
        packageName: String?,
        domainId: String,
    ): Int? {
        if (store == null || packageName.isNullOrBlank()) return null
        val override = HookDomainOverrideStore.fromRaw(
            store.getTargetFontHookDomainsRaw(packageName)
        )
        if (!override.customPathEnabled || !override.enabledKnownDomains.contains(domainId)) {
            return null
        }
        return override.domainScalePercents[domainId]
            ?.takeIf { Registry.isDomainScalePercentValid(it) }
    }

    /** Active app-process font target for one hook domain, including its own scale override. */
    @JvmStatic
    fun resolveActiveDomainTargetPercent(
        store: DpisConfigStore?,
        packageName: String,
        domainId: String,
    ): Int? {
        val basePercent = resolveActiveAppTargetPercent(store, packageName) ?: return null
        return resolveDomainScalePercent(store, packageName, domainId) ?: basePercent
    }

    @JvmStatic
    fun resolve(store: DpisConfigStore?, packageName: String, currentFontScale: Float): Result {
        val original = if (currentFontScale > 0f) currentFontScale else 1.0f
        val basePercent =
            if (store != null) store.getTargetFontScalePercent(packageName) else null
        val targetPercent = if (store != null && basePercent != null) {
            resolveDomainScalePercent(store, packageName, Registry.ID_RESOURCES_FONT)
                ?: basePercent
        } else {
            basePercent
        }
        val mode = if (store != null)
            store.getTargetFontApplyMode(packageName)
        else
            FontApplyMode.OFF
        val systemHookEnabled = store == null || store.isSystemServerHooksEnabled()
        val effectiveMode = EffectiveModeResolver.resolveFontMode(mode, systemHookEnabled)
        val fontEnabled = FontApplyMode.isEnabled(effectiveMode)
        val effective = if (fontEnabled && targetPercent != null)
            (targetPercent / 100.0f)
        else
            original
        return Result(
            original, effective, targetPercent,
            abs(effective - original) > EPSILON
        )
    }

    @JvmStatic
    fun resolveForResources(
        store: DpisConfigStore?,
        packageName: String,
        currentFontScale: Float
    ): Result {
        return resolveForResources(null, store, packageName, currentFontScale)
    }

    @JvmStatic
    fun resolveForResources(
        resourceScope: Any?,
        store: DpisConfigStore?,
        packageName: String,
        currentFontScale: Float,
    ): Result = resolveForResourcesInternal(
        resourceScope, store, packageName, currentFontScale, false,
    )

    @JvmStatic
    fun resolveForResourcesWithOwnerReuse(
        resourceScope: Any?,
        store: DpisConfigStore?,
        packageName: String,
        currentFontScale: Float,
    ): Result = resolveForResourcesInternal(
        resourceScope, store, packageName, currentFontScale, true,
    )

    private fun resolveForResourcesInternal(
        resourceScope: Any?,
        store: DpisConfigStore?,
        packageName: String,
        currentFontScale: Float,
        ownerReuseEnabled: Boolean,
    ): Result {
        val captureActive = RuntimeTransport.isCaptureActive
        val snapshotStartedAt = if (captureActive) System.nanoTime() else 0L
        val route = ProcessRuntimeSnapshotRegistry.forPackage(packageName)
        val snapshot = route?.font
        val targetFactor = snapshot?.targetFactor ?: targetFactorForResources(store, packageName)
        val snapshotPath = when {
            route == null -> "route_snapshot_missing"
            snapshot == null -> "font_snapshot_missing"
            snapshot.enabled -> "font_route_enabled"
            else -> "font_route_off"
        }
        if (captureActive) {
            RuntimeHotPathEvents.recordBodySample(
                packageName,
                "font.resources.snapshot",
                System.nanoTime() - snapshotStartedAt,
                snapshotPath,
            )
        }
        if (ownerReuseEnabled && resourceScope != null && route != null && snapshot != null) {
            val cacheCheckStartedAt = if (captureActive) System.nanoTime() else 0L
            val cached = ResourcesFontScheduler.cachedResolution(
                resourceScope,
                packageName,
                route.generation,
                currentFontScale,
                targetFactor,
            )
            if (cached != null) {
                if (captureActive) {
                    RuntimeHotPathEvents.recordBodySample(
                        packageName,
                        "font.resources.resolve",
                        System.nanoTime() - cacheCheckStartedAt,
                        if (cached.changed) "owner_reuse_hit_changed" else "owner_reuse_hit_same_value",
                    )
                }
                return cached
            }
        }
        // Store-backed fallbacks stay uncached; only a concrete owner with an
        // immutable process route can safely reuse scheduler arbitration.
        if (resourceScope != null && targetFactor > 0f) {
            val observeStartedAt = if (captureActive) System.nanoTime() else 0L
            ResourcesFontScheduler.observeResourcesFontScale(
                resourceScope,
                packageName,
                if (currentFontScale > 0f) currentFontScale else 1.0f,
                targetFactor,
            )
            if (captureActive) {
                RuntimeHotPathEvents.recordBodySample(
                    packageName,
                    "font.resources.observe",
                    System.nanoTime() - observeStartedAt,
                    "scheduler_observe",
                )
            }
        }
        val resolveStartedAt = if (captureActive) System.nanoTime() else 0L
        val resolved = snapshot?.let {
            resolveFromSnapshot(it, currentFontScale)
        } ?: resolve(store, packageName, currentFontScale)
        val stateVersionBeforeSuppression = ResourcesFontScheduler.stateVersion()
        val result = ResourcesFontScheduler.maybeSuppressResourcesFont(
            resourceScope,
            packageName,
            resolved,
        )
        if (ownerReuseEnabled && resourceScope != null && route != null && snapshot != null) {
            ResourcesFontScheduler.rememberResolution(
                resourceScope,
                packageName,
                route.generation,
                currentFontScale,
                targetFactor,
                stateVersionBeforeSuppression,
                result,
            )
        }
        val resolvePath = when {
            snapshot == null -> if (result.changed) "store_fallback_changed" else "store_fallback_same_value"
            !snapshot.enabled -> if (result.changed) "font_route_off_changed" else "font_route_off_same_value"
            result.changed -> "route_snapshot_changed"
            else -> "route_snapshot_same_value"
        }
        if (captureActive) {
            RuntimeHotPathEvents.recordBodySample(
                packageName,
                "font.resources.resolve",
                System.nanoTime() - resolveStartedAt,
                resolvePath,
            )
        }
        return result
    }

    private fun resolveFromSnapshot(
        snapshot: FontRouteDecision,
        currentFontScale: Float,
    ): Result {
        val original = if (currentFontScale > 0f) currentFontScale else 1.0f
        val effective = if (snapshot.enabled) snapshot.targetFactor else original
        return Result(
            original,
            effective,
            snapshot.targetPercent,
            abs(effective - original) > EPSILON,
        )
    }

    @JvmStatic
    fun targetFactorForResources(store: DpisConfigStore?, packageName: String): Float {
        ProcessRuntimeSnapshotRegistry.forPackage(packageName)?.font?.let {
            return it.targetFactor
        }
        val targetPercent = resolveActiveDomainTargetPercent(
            store,
            packageName,
            Registry.ID_RESOURCES_FONT,
        )
        if (targetPercent == null || targetPercent <= 0) {
            return 0f
        }
        return targetPercent / 100.0f
    }

    @JvmStatic
    fun applyToConfiguration(config: Configuration?, result: Result?): Boolean {
        if (config == null || result == null || !result.changed || result.effective <= 0f) {
            return false
        }
        config.fontScale = result.effective
        return true
    }

    @JvmStatic
    // Preserve Android's framework metric field semantics for resource emulation.
    @Suppress("DEPRECATION")
    fun applyScaledDensity(metrics: DisplayMetrics?, config: Configuration?) {
        if (metrics == null || config == null) {
            return
        }
        val baseDensityDpi = if (metrics.densityDpi > 0) metrics.densityDpi else config.densityDpi
        if (baseDensityDpi <= 0) {
            return
        }
        metrics.scaledDensity = DensityOverride.scaledDensityFrom(baseDensityDpi, config.fontScale)
    }

    @JvmStatic
    fun shouldForceTextUnit(unit: Int): Boolean {
        // SP has already been affected by config.fontScale/scaledDensity.
        return unit == TypedValue.COMPLEX_UNIT_PX || unit == TypedValue.COMPLEX_UNIT_DIP || unit == TypedValue.COMPLEX_UNIT_PT || unit == TypedValue.COMPLEX_UNIT_IN || unit == TypedValue.COMPLEX_UNIT_MM
    }

    @JvmStatic
    fun toPx(unit: Int, size: Float, metrics: DisplayMetrics?): Float {
        if (metrics == null) {
            return size
        }
        if (unit == TypedValue.COMPLEX_UNIT_PX) {
            return size
        }
        return TypedValue.applyDimension(unit, size, metrics)
    }

    class Result(
        @JvmField val original: Float,
        @JvmField val effective: Float,
        @JvmField val targetPercent: Int?,
        @JvmField val changed: Boolean
    )
}
