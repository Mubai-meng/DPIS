package io.github.kwensiu.dpis.runtime.systemserver

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

class ReflectionProbeCache {
    private val allFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val fieldCache =
        ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Optional<Field>>>()
    private val noArgMethodCache =
        ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Optional<Method>>>()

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
        // old `FieldKey(type, name)` allocated one object per read.
        val perType = fieldCache.computeIfAbsent(type) { ConcurrentHashMap<String, Optional<Field>>() }
        return perType
            .computeIfAbsent(fieldName) { name -> resolveField(type, name) }
            .orElse(null)
    }

    fun findNoArgMethod(type: Class<*>?, methodName: String?): Method? {
        if (type == null || methodName.isNullOrEmpty()) {
            return null
        }
        val perType =
            noArgMethodCache.computeIfAbsent(type) { ConcurrentHashMap<String, Optional<Method>>() }
        return perType
            .computeIfAbsent(methodName) { name -> resolveNoArgMethod(type, name) }
            .orElse(null)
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

    private fun resolveField(type: Class<*>, name: String): Optional<Field> {
        var current: Class<*>? = type
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                makeAccessible(field)
                return Optional.of(field)
            } catch (_: ReflectiveOperationException) {
                current = current.superclass
            }
        }
        return Optional.empty()
    }

    private fun resolveNoArgMethod(type: Class<*>, name: String): Optional<Method> =
        try {
            Optional.of(type.getMethod(name))
        } catch (_: ReflectiveOperationException) {
            Optional.empty()
        }

    private fun makeAccessible(field: Field) {
        try {
            field.isAccessible = true
        } catch (_: RuntimeException) {
            // A field that refuses access stays inaccessible; the caller's own
            // exception handling skips it.
        }
    }
}
