package com.example.regroup.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The real Keychain on the iPhone simulator: write, read back, replace, set aside, delete.
 * A test binary with no app around it may have no Keychain access at all (-34018, missing
 * entitlement); then there is nothing to check here and the test says so and passes.
 */
class KeychainSlotTest {
    private val service = "karte.session.test"
    private val account = "test-" + Random.nextLong().toULong().toString(16)

    @Test
    fun roundTripsThroughTheRealKeychain() {
        val slot = KeychainSlot(service, account)
        try {
            slot.write("first")
        } catch (e: KeychainException) {
            if (STRICT_PROBE && e.message.orEmpty().endsWith("-34018")) error("probe: no Keychain access in the test binary (-34018)")
            if (e.message.orEmpty().endsWith("-34018")) {
                println("KeychainSlotTest: no Keychain access in this test binary (-34018), skipped")
                return
            }
            throw e
        }
        try {
            assertEquals("first", slot.read())
            slot.write("second") // an update of the same item
            assertEquals("second", slot.read())

            assertTrue(slot.setAside())
            assertNull(slot.read(), "set aside leaves nothing in the main item")
            assertEquals(listOf("second"), slot.readAside().map { it.getOrThrow() })

            slot.write("third") // the main item can be written again beside the copy set aside
            assertEquals("third", slot.read())
            slot.delete()
            assertNull(slot.read())
            slot.delete() // deleting nothing is fine
        } finally {
            cleanUp()
        }
    }

    private fun cleanUp() {
        runCatching { KeychainSlot(service, account).delete() }
        (1..5).forEach { runCatching { KeychainSlot(service, "$account-aside-$it").delete() } }
    }
}

/** One CI run only: fail instead of skipping, to learn whether the simulator test binary has Keychain access. */
private const val STRICT_PROBE = true
