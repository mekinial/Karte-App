package com.example.regroup.core

import kotlin.random.Random

/**
 * For the iPhone CI only (KARTE_KEYCHAIN_CHECK=1): runs the sign-in's Keychain steps on a test
 * item inside the real app, signed as on a phone, and says "Keychain OK" or what failed. The
 * test binary of the shared code may have no Keychain access, so this is where it's really tried.
 */
object KeychainCheck {
    const val OK = "Keychain OK"

    fun run(): String {
        val service = "karte.keychain-check"
        val account = "check-" + Random.nextLong().toULong().toString(16)
        val slot = KeychainSlot(service, account)
        return try {
            slot.write("first")
            check(slot.read() == "first") { "read after write" }
            slot.write("second")
            check(slot.read() == "second") { "read after update" }
            check(slot.setAside()) { "set aside" }
            check(slot.read() == null) { "main item after set aside" }
            check(slot.readAside().map { it.getOrThrow() } == listOf("second")) { "copy set aside" }
            slot.delete()
            check(slot.read() == null) { "read after delete" }
            OK
        } catch (e: Exception) {
            "Keychain failed: " + (e.message ?: e::class.simpleName)
        } finally {
            runCatching { slot.delete() }
            (1..5).forEach { runCatching { KeychainSlot(service, "$account-aside-$it").delete() } }
        }
    }
}
