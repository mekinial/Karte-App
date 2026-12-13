package com.example.regroup.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The real Keychain on the iPhone simulator: write, read back, replace, set aside, delete.
 * A test binary with no app around it may have no Keychain at all (-34018 or -25291; the
 * signed app checks it in the iPhone CI instead, KeychainCheck); then the test says so and passes.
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
            if (STRICT_PROBE && noKeychainHere(e)) error("probe: no Keychain in the test binary")
            if (noKeychainHere(e)) {
                println("KeychainSlotTest: no Keychain in this test binary, skipped")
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

    /** -34018 (missing entitlement) or -25291 (no keychain available): a bare test binary, not a bug. */
    private fun noKeychainHere(e: KeychainException) =
        e.message.orEmpty().let { it.endsWith("-34018") || it.endsWith("-25291") }

    private fun cleanUp() {
        runCatching { KeychainSlot(service, account).delete() }
        (1..5).forEach { runCatching { KeychainSlot(service, "$account-aside-$it").delete() } }
    }
}

/** True fails instead of skipping on -34018 (to learn whether this test binary has Keychain access). */
private const val STRICT_PROBE = false
