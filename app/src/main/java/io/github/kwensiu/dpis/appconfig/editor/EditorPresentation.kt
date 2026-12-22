package io.github.kwensiu.dpis.appconfig.editor

import io.github.kwensiu.dpis.appconfig.AppConfigInput
import io.github.kwensiu.dpis.appconfig.WechatDpiConfig
import io.github.kwensiu.dpis.applist.AppListItem
import io.github.kwensiu.dpis.fonts.runtime.FontApplyMode
import io.github.kwensiu.dpis.ui.ConfigEditorDestination
import io.github.kwensiu.dpis.viewport.ViewportTargetType

/** Immutable Compose-facing projection for the per-app configuration editor. */
class EditorPresentation private constructor() {
    interface Actions {
        fun updateViewportInput(value: String)
        fun changeViewportMode(targetType: String)
        fun updateFontInput(value: String)
        fun changeFontMode(mode: String)
        fun updateWechatDpiInput(value: String)
        fun showWechatDpiHelp()
        fun updateTypeface(typefaceId: String)
        fun updateHookChain(rawDomains: String, resetDomains: Boolean, viewportApplyMode: String, resetViewportApplyMode: Boolean)
        fun navigate(destination: ConfigEditorDestination)
        fun reset()
        fun toggleScope()
        fun toggleDpisEnabled()
        fun toggleSettingsValueSync()
        fun startProcess()
        fun restartProcess()
        fun stopProcess()
        fun startFeedbackDiagnostic()
        fun save()
        fun close()
    }

    class State(
        @JvmField val item: AppListItem,
        versionName: String?,
        @JvmField val draft: EditorDraft,
        typefaceSelectorText: String?,
        hookChainText: String?,
        @JvmField val dirty: Boolean,
        @JvmField val chip: AppConfigEditorChip,
        @JvmField val saveFeedbackVisible: Boolean,
        @JvmField val systemHooksEnabled: Boolean,
        automaticFontHookDomains: Set<String>,
        destination: ConfigEditorDestination?,
        @JvmField val actions: Actions,
        @JvmField val settingsValueSyncEnabled: Boolean = true,
    ) {
        @JvmField val versionName: String = versionName ?: ""
        @JvmField val typefaceSelectorText: String = typefaceSelectorText ?: ""
        @JvmField val hookChainText: String = hookChainText ?: ""
        @JvmField val automaticFontHookDomains: Set<String> = automaticFontHookDomains.toSet()
        @JvmField val destination: ConfigEditorDestination = destination ?: ConfigEditorDestination.MAIN
        @JvmField val viewportInputValid = AppConfigInput.isViewportInputValid(
            draft.viewportInputFor(draft.viewportMode), draft.viewportMode,
        )
        @JvmField val fontInputValid = AppConfigInput.isFontScaleInputValid(draft.fontInput)
        @JvmField val wechatDpiInputValid = !WechatDpiConfig.appliesTo(item.packageName)
            || WechatDpiConfig.isInputValid(draft.wechatDpiInput)
        @JvmField val saveEnabled = viewportInputValid && fontInputValid && wechatDpiInputValid

        fun usesAbsoluteViewport(): Boolean = ViewportTargetType.ABSOLUTE_DP == ViewportTargetType.normalize(draft.viewportMode)
        fun usesSystemFontMode(): Boolean = FontApplyMode.SYSTEM_EMULATION == FontApplyMode.normalize(draft.fontMode)
        /**
         * Settings-value sync only exists for system emulation: compat mode keeps the source
         * value untouched, so showing the switch there would promise an effect it must not have.
         */
        fun showsSettingsValueSync(): Boolean =
            usesSystemFontMode() && AppConfigInput.parseFontScalePercentOrNull(draft.fontInput) != null
        fun showsWechatDpi(): Boolean = WechatDpiConfig.appliesTo(item.packageName)
        val isDpisEnabled: Boolean get() = draft.dpisEnabled
        val isScopeSelected: Boolean get() = draft.scopeSelected
    }
}
