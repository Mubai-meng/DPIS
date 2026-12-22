package io.github.kwensiu.dpis.hooks

import io.github.kwensiu.dpis.hooks.SystemFrameworkScope
import io.github.kwensiu.dpis.hooks.SystemScopeCoordinator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemScopeCoordinatorBehaviorTest {
    @Test
    fun systemScopeResolverAcceptsSystemAliases() {
        assertTrue(SystemFrameworkScope.containsSystemScope(setOf("system")))
        assertTrue(SystemFrameworkScope.containsSystemScope(setOf("android")))
        assertFalse(SystemFrameworkScope.containsSystemScope(setOf("com.example.app")))
    }

    @Test
    fun systemFrameworkScopeAliasesAreNotUserAppTargets() {
        assertTrue(SystemFrameworkScope.isFrameworkScopePackage("system"))
        assertTrue(SystemFrameworkScope.isFrameworkScopePackage("android"))
        assertFalse(SystemFrameworkScope.isFrameworkScopePackage("com.example.app"))
    }

    @Test
    fun modernRequiresScopeWhenServiceAvailable() = assertFalse(
        SystemScopeCoordinator.resolveSystemHookEffectiveEnabled(true, true, false),
    )
}
