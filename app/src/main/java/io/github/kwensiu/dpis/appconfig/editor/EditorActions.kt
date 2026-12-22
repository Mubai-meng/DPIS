package io.github.kwensiu.dpis.appconfig.editor

import io.github.kwensiu.dpis.appconfig.AppConfigProcessAction
import io.github.kwensiu.dpis.applist.AppListItem
import io.github.kwensiu.dpis.ui.ConfigEditorDestination

/** Builds immutable-draft actions without owning Activity state or side effects. */
object EditorActions {
    interface Host {
        fun updateDraft(draft: EditorDraft)
        fun resetDraft()
        fun showWechatDpiHelp()
        fun navigate(destination: ConfigEditorDestination)
        fun toggleScope(currentlySelected: Boolean, onSelected: Runnable, onDeselected: Runnable)
        fun setDpisEnabled(enabled: Boolean): Boolean
        fun setSettingsValueSyncEnabled(enabled: Boolean): Boolean
        fun executeProcessAction(action: AppConfigProcessAction)
        fun startFeedbackDiagnostic(draft: EditorDraft)
        fun save(draft: EditorDraft)
        fun close()
    }

    @JvmStatic
    @JvmOverloads
    fun create(
        host: Host,
        item: AppListItem,
        draft: EditorDraft,
        settingsValueSyncEnabled: Boolean = true,
    ): EditorPresentation.Actions =
        object : EditorPresentation.Actions {
            override fun updateViewportInput(value: String) =
                host.updateDraft(draft.withViewportInput(draft.viewportMode, value))

            override fun changeViewportMode(targetType: String) =
                host.updateDraft(draft.withViewportMode(targetType))

            override fun updateFontInput(value: String) = host.updateDraft(draft.withFontInput(value))
            override fun changeFontMode(mode: String) = host.updateDraft(draft.withFontMode(mode))
            override fun updateWechatDpiInput(value: String) =
                host.updateDraft(draft.withWechatDpiInput(value))

            override fun showWechatDpiHelp() = host.showWechatDpiHelp()
            override fun updateTypeface(typefaceId: String) = host.updateDraft(draft.withAdvancedConfig(
                typefaceId, draft.draftFontHookDomainsRaw, draft.viewportApplyMode,
                draft.fontHookDomainsResetRequested, draft.viewportApplyModeResetRequested,
            ))

            override fun updateHookChain(
                rawDomains: String,
                resetDomains: Boolean,
                viewportApplyMode: String,
                resetViewportApplyMode: Boolean,
            ) = host.updateDraft(draft.withAdvancedConfig(
                draft.selectedTypefaceId, rawDomains, viewportApplyMode,
                resetDomains, resetViewportApplyMode,
            ))

            override fun navigate(destination: ConfigEditorDestination) = host.navigate(destination)
            override fun reset() = host.resetDraft()
            override fun toggleScope() = host.toggleScope(
                draft.scopeSelected,
                Runnable { host.updateDraft(draft.withScopeSelected(true)) },
                Runnable { host.updateDraft(draft.withScopeSelected(false)) },
            )
            override fun toggleDpisEnabled() {
                val enabled = !draft.dpisEnabled
                if (host.setDpisEnabled(enabled)) host.updateDraft(draft.withDpisEnabled(enabled))
            }
            override fun toggleSettingsValueSync() {
                // The switch persists on its own and is not part of the draft, so re-render the
                // same draft to pick the stored value instead of marking the sheet unsaved.
                if (host.setSettingsValueSyncEnabled(!settingsValueSyncEnabled)) {
                    host.updateDraft(draft)
                }
            }
            override fun startProcess() = host.executeProcessAction(AppConfigProcessAction.START)
            override fun restartProcess() = host.executeProcessAction(AppConfigProcessAction.RESTART)
            override fun stopProcess() = host.executeProcessAction(AppConfigProcessAction.STOP)
            override fun startFeedbackDiagnostic() = host.startFeedbackDiagnostic(draft)
            override fun save() = host.save(draft)
            override fun close() = host.close()
        }
}
