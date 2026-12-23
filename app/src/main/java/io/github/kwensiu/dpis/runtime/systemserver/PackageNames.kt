package io.github.kwensiu.dpis.runtime.systemserver

import io.github.kwensiu.dpis.runtime.webapk.WebApkCarrierResolver

data class PackageUidEvidence(
    val uid: Int,
    val source: String,
)

object PackageNames {
    private const val MAX_RECURSION_DEPTH = 4
    // A relayout/layout hook receives framework objects such as WindowState and
    // DisplayContent whose full field graph cannot be walked per callback. Keep
    // the recursive search strictly bounded: a small node budget and shallow
    // generic field walk find real package owners without an allocation storm.
    private const val MAX_VISITED_NODES = 96
    private const val MAX_WALK_FIELDS = 32
    private val STRING_METHOD_NAMES = arrayOf(
        "getOwningPackage",
        "getPackageName",
        "getPackage",
        "getOpPackageName",
    )
    private val OBJECT_METHOD_NAMES = arrayOf(
        "getIntent",
        "getComponent",
        "getActivityInfo",
        "getApplicationInfo",
        "getRequest",
        "getTargetActivity",
        "getOrigActivity",
        "getRealActivity",
    )
    private val STRING_FIELD_NAMES = arrayOf(
        "packageName", "mPackageName", "package", "launchedFromPackage",
    )
    private val OBJECT_FIELD_NAMES = arrayOf(
        "mAttrs",
        "intent",
        "mIntent",
        "component",
        "mComponent",
        "activityInfo",
        "info",
        "mInfo",
        "mActivityRecord",
        "activityRecord",
        "applicationInfo",
        "request",
        "mRequest",
        "targetActivity",
        "origActivity",
        "realActivity",
    )

    @JvmStatic
    fun find(self: Any?, args: List<*>): String? {
        val budget = SearchBudget()
        findRecursive(self, 0, budget)?.let { return it }
        for (arg in args) {
            if (budget.remaining <= 0) break
            findRecursive(arg, 0, budget)?.let { return it }
        }
        return null
    }

    @JvmStatic
    fun findUid(packageName: String?, self: Any?, args: List<*>?): Int? =
        findUidEvidence(packageName, self, args)?.uid

    @JvmStatic
    fun findUidEvidence(
        packageName: String?,
        self: Any?,
        args: List<*>?,
    ): PackageUidEvidence? =
        findUidEvidenceRecursive(self, packageName, 0)
            ?: args.orEmpty().firstNotNullOfOrNull {
                findUidEvidenceRecursive(it, packageName, 0)
            }

    private fun findUidEvidenceRecursive(
        target: Any?,
        packageName: String?,
        depth: Int,
    ): PackageUidEvidence? {
        if (target == null || depth > MAX_RECURSION_DEPTH) return null
        if (target is android.content.pm.ApplicationInfo &&
            target.packageName == packageName && target.uid > 0
        ) {
            return PackageUidEvidence(target.uid, "application_info")
        }
        if (target is android.content.pm.ActivityInfo && target.packageName == packageName) {
            return target.applicationInfo?.uid?.takeIf { it > 0 }?.let {
                PackageUidEvidence(it, "activity_info.application_info")
            }
        }
        for (fieldName in OBJECT_FIELD_NAMES) {
            findUidEvidenceRecursive(
                Reflection.readField(target, fieldName),
                packageName,
                depth + 1
            )
                ?.let { return it }
        }
        return null
    }


    @JvmStatic
    fun findPackageNameForTest(self: Any?, vararg args: Any?): String? {
        val values = ArrayList<Any?>()
        values.addAll(args)
        return find(self, values)
    }

    @JvmStatic
    fun collectWebApkOwners(value: String?, output: MutableSet<String>?, maxCount: Int) {
        if (output == null || output.size >= maxCount) {
            return
        }
        for (owner in WebApkCarrierResolver.collectOwnerPackagesFromText(
            value, maxCount - output.size,
        )) {
            if (owner != null) {
                output.add(owner)
            }
            if (output.size >= maxCount) {
                return
            }
        }
    }

    @JvmStatic
    fun collectFromText(value: String?, output: MutableSet<String>?, maxCount: Int) {
        if (value.isNullOrEmpty() || output == null || maxCount <= 0) {
            return
        }
        var index = value.indexOf("com.")
        while (index in 0 until value.length) {
            var end = index
            while (end < value.length) {
                val c = value[end]
                if (c.isLetterOrDigit() || c == '_' || c == '.') {
                    end++
                    continue
                }
                break
            }
            if (end > index) {
                val candidate = value.substring(index, end)
                if (isLikely(candidate)) {
                    output.add(candidate)
                    if (output.size >= maxCount) {
                        return
                    }
                }
            }
            index = value.indexOf("com.", index + 4)
        }
    }

    @JvmStatic
    fun isLikely(value: String?): Boolean {
        if (value == null) {
            return false
        }
        val trimmed = value.trim()
        return !(trimmed.isEmpty() ||
                trimmed.length > 256 ||
                !trimmed.contains(".") ||
                trimmed.contains(" ") ||
                trimmed.contains("/") ||
                trimmed.contains("{") ||
                trimmed.contains("}")) && trimmed[0].isLowerCase()
    }

    private class SearchBudget(var remaining: Int = MAX_VISITED_NODES)

    private fun findRecursive(target: Any?, depth: Int, budget: SearchBudget): String? {
        if (target == null || depth > MAX_RECURSION_DEPTH || budget.remaining <= 0) {
            return null
        }
        if (target is String) {
            return if (isLikely(target)) target else null
        }
        budget.remaining--
        for (methodName in STRING_METHOD_NAMES) {
            val fromMethod = Reflection.invokeStringMethod(
                target, methodName,
            )
            if (fromMethod != null) {
                return fromMethod
            }
        }
        for (methodName in OBJECT_METHOD_NAMES) {
            if (budget.remaining <= 0) return null
            val nestedPackage = findRecursive(
                Reflection.invokeObjectMethod(target, methodName),
                depth + 1,
                budget,
            )
            if (nestedPackage != null) {
                return nestedPackage
            }
        }
        for (fieldName in STRING_FIELD_NAMES) {
            val value = Reflection.readField(target, fieldName)
            if (value is String && isLikely(value)) {
                return value
            }
        }
        for (fieldName in OBJECT_FIELD_NAMES) {
            if (budget.remaining <= 0) return null
            val nestedPackage = findRecursive(
                Reflection.readField(target, fieldName),
                depth + 1,
                budget,
            )
            if (nestedPackage != null) {
                return nestedPackage
            }
        }
        val allFields = Reflection.getAllFields(target.javaClass)
        if (depth <= 1 && allFields.size <= MAX_WALK_FIELDS) {
            for (field in allFields) {
                if (budget.remaining <= 0) return null
                if (field.type.isPrimitive || field.type.isEnum) {
                    continue
                }
                try {
                    field.isAccessible = true
                    val nested = field.get(target)
                    if (nested == null || nested === target || field.name == "this\$0") {
                        continue
                    }
                    val value = findRecursive(nested, depth + 1, budget)
                    if (value != null) {
                        return value
                    }
                } catch (_: Exception) {
                    // Continue probing inaccessible or platform-owned fields.
                }
            }
        }
        // Text extraction walks toString() of the object, which is prohibitively
        // large for WindowState/DisplayContent-style framework objects. Only
        // use it for small wrapper objects at the search root.
        if (depth == 0 || allFields.size <= MAX_WALK_FIELDS) {
            return extractFromText(target.toString())
        }
        return null
    }

    private fun extractFromText(value: String?): String? {
        val webApkOwner = WebApkCarrierResolver.ownerPackageFromText(value)
        if (webApkOwner != null) {
            return webApkOwner
        }
        val candidates = LinkedHashSet<String>()
        collectFromText(value, candidates, 1)
        return candidates.firstOrNull()
    }
}
