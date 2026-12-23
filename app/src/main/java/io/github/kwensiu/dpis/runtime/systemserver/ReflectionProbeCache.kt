package io.github.kwensiu.dpis.runtime.systemserver

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class ReflectionProbeCache {
    private val allFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val fieldCache =
        ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>()
    private val noArgMethodCache =
        ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>()

    fun getAllFields(type: Class<*>?): List<Field> {
        if (type == null) {
            return Collections.emptyList()
        }
        return allFieldsCache.computeIfAbsent(type, ::collectAllFields)
    }

    fun findField(type: Class<*>?, fieldName: String?): Field? {
        if (type == null || fieldName.isNullOrEmpty()) {
            return null
        }
        // Nested maps instead of a data-class key: the receiver reads fields from
        // system_server hot hooks (relayout, config dispatch, display info) and the
        // old `FieldKey(type, name)` allocated one object per read. The cached value
        // is either a Field or the shared MISS marker, so a hit allocates nothing.
        val perType = fieldCache[type] ?: putTypeMap(fieldCache, type)
        val cached = perType[fieldName]
        if (cached != null) {
            return cached as? Field
        }
        val resolved = resolveField(type, fieldName) ?: MISS
        val existing = perType.putIfAbsent(fieldName, resolved)
        return ((existing ?: resolved) as? Field)
    }

    fun findNoArgMethod(type: Class<*>?, methodName: String?): Method? {
        if (type == null || methodName.isNullOrEmpty()) {
            return null
        }
        val perType = noArgMethodCache[type] ?: putTypeMap(noArgMethodCache, type)
        val cached = perType[methodName]
        if (cached != null) {
            return cached as? Method
        }
        val resolved = resolveNoArgMethod(type, methodName) ?: MISS
        val existing = perType.putIfAbsent(methodName, resolved)
        return ((existing ?: resolved) as? Method)
    }

    private fun putTypeMap(
        cache: ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>,
        type: Class<*>,
    ): ConcurrentHashMap<String, Any> {
        val created = ConcurrentHashMap<String, Any>()
        return cache.putIfAbsent(type, created) ?: created
    }

    private fun collectAllFields(type: Class<*>): List<Field> {
        val fields = ArrayList<Field>()
        var current: Class<*>? = type
        while (current != null) {
            Collections.addAll(fields, *current.declaredFields)
            current = current.superclass
        }
        // Accessibility is a property of the cached Field instance, so set it once
        // here instead of on every probe of every field of every object.
        for (field in fields) {
            makeAccessible(field)
        }
        return Collections.unmodifiableList(fields)
    }

    private fun resolveField(type: Class<*>, name: String): Field? {
        var current: Class<*>? = type
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                makeAccessible(field)
                return field
            } catch (_: ReflectiveOperationException) {
                current = current.superclass
            }
        }
        return null
    }

    private fun resolveNoArgMethod(type: Class<*>, name: String): Method? =
        try {
            type.getMethod(name)
        } catch (_: ReflectiveOperationException) {
            null
        }

    private fun makeAccessible(field: Field) {
        try {
            field.isAccessible = true
        } catch (_: RuntimeException) {
            // A field that refuses access stays inaccessible; the caller's own
            // exception handling skips it.
        }
    }

    private companion object {
        private val MISS = Any()
    }
}
