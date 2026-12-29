package io.github.edestuss.mkc_middleware

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiddlewareRegistryTest {
    @Test
    fun registrationsPreserveInsertionOrder() {
        val registry = MiddlewareRegistry<String>()

        registry.add("first")
        registry.add("second")
        registry.add("third")

        assertEquals(listOf("first", "second", "third"), registry.snapshot())
    }

    @Test
    fun registrationCanBeRemovedAndCloseIsIdempotent() {
        val registry = MiddlewareRegistry<String>()
        val first = registry.add("first")
        registry.add("second")

        first.close()
        first.close()

        assertEquals(listOf("second"), registry.snapshot())
    }

    @Test
    fun snapshotIsNotChangedByLaterRegistryMutations() {
        val registry = MiddlewareRegistry<String>()
        registry.add("first")
        val snapshot = registry.snapshot()

        registry.add("second")
        registry.clear()

        assertEquals(listOf("first"), snapshot)
        assertTrue(registry.snapshot().isEmpty())
    }

    @Test
    fun clearingRegistryDoesNotMakeRegistrationHandleUnsafe() {
        val registry = MiddlewareRegistry<String>()
        val registration = registry.add("first")

        registry.clear()
        registration.close()

        assertTrue(registry.snapshot().isEmpty())
    }
}
