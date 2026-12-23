package io.github.kwensiu.dpis.runtime.systemserver

import io.github.kwensiu.dpis.runtime.webapk.WebApkCarrierResolver
import kotlin.math.min

object HotPathInspector {
    @JvmStatic
    fun shouldInspectHotEntry(
        entryName: String?,
        self: Any?,
        args: List<*>?,
        configuredPackages: Set<String>?,
    ): Boolean {
        if (!EntryRoute.isHotEntry(entryName)) {
            return true
        }
        if (configuredPackages.isNullOrEmpty()) {
            return false
        }
        if (inspectObject(self, configuredPackages)) {
            return true
        }
        if (args.isNullOrEmpty()) {
            return false
        }
        val maxArgs = min(args.size, maxArgsToInspect(entryName))
        for (i in 0 until maxArgs) {
            if (inspectObject(args[i], configuredPackages)) {
                return true
            }
        }
        return false
    }

    private fun inspectObject(value: Any?, configuredPackages: Set<String>): Boolean {
        if (value == null) return false
        if (value is String) return containsConfiguredPackageHint(value, configuredPackages)
        if (value is Number || value is Boolean || value is Char) return false
        if (value.javaClass.name == "com.android.server.wm.DisplayPolicy") {
            // DisplayPolicy is the hook receiver, not a window owner. Calling its
            // toString on every layout pass allocated for no package hint.
            return false
        }
        val owners = RelayoutWindow.ownerPackages(value)
        if (owners.isNotEmpty()) {
            // An object carrying explicit owner packages is authoritative: skip
            // WindowState.toString() (large string allocation) on hot layout paths.
            for (owner in owners) {
                if (configuredPackages.contains(owner)) {
                    return true
                }
            }
            return false
        }
        return containsConfiguredPackageHint(value.toString(), configuredPackages)
    }

    private fun maxArgsToInspect(entryName: String?): Int =
        if (EntryRoute.isRelayoutDispatch(entryName)) 8 else 3

    private fun containsConfiguredPackageHint(
        text: String?,
        configuredPackages: Set<String>?,
    ): Boolean {
        if (text.isNullOrEmpty() || configuredPackages.isNullOrEmpty()) {
            return false
        }
        for (webApkOwner in WebApkCarrierResolver.collectOwnerPackagesFromText(
            text,
            configuredPackages.size,
        )) {
            if (configuredPackages.contains(webApkOwner)) {
                return true
            }
        }
        for (configuredPackage in configuredPackages) {
            if (configuredPackage.isNotEmpty() && text.contains(configuredPackage)) {
                return true
            }
        }
        return false
    }

}
