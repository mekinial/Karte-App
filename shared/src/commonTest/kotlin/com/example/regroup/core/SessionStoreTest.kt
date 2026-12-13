package com.example.regroup.core

import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class SessionStoreTest {

    private class MapStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: String) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    /** XORs with a key byte; [broken] makes every call throw, as a broken Keystore does. */
    private class FakeCipher(var key: Byte = 0x5A, var broken: Boolean = false) : SessionCipher {
        override fun encrypt(plain: ByteArray): ByteArray = seal(plain)
        override fun decrypt(sealed: ByteArray): ByteArray {
            val opened = seal(sealed)
            check(opened.firstOrNull() == '{'.code.toByte()) { "Bad tag" }
            return opened
        }
        private fun seal(bytes: ByteArray): ByteArray {
            check(!broken) { "Keystore broken" }
            return ByteArray(bytes.size) { (bytes[it].toInt() xor key.toInt()).toByte() }
        }
    }

    private val key = plainSessionKey(BackendConfig.URL)
    private val plain = MapStore()
    private val cipher = FakeCipher()
    private val logs = mutableListOf<String>()
    private val manager = EncryptedSessionManager(
        secure = CipherSlot(plain, ENCRYPTED_KEY, cipher),
        plain = plain,
        plainKeys = listOf(key, LEGACY_PLAIN_SESSION_KEY),
        log = { logs += it },
    )
    private val json = Json { encodeDefaults = true }

    private fun session(token: String, expiresAt: Long = 1_800_000_000) = UserSession(
        accessToken = "access-$token",
        refreshToken = "refresh-$token",
        providerRefreshToken = null,
        providerToken = null,
        expiresIn = 3600,
        tokenType = "bearer",
        user = null,
        type = "",
        expiresAt = Instant.fromEpochSeconds(expiresAt),
    )

    private fun plainJson(s: UserSession) = json.encodeToString(UserSession.serializer(), s)

    @Test
    fun keyMatchesSupabaseKtDefault() {
        assertEquals("sb-xwlijvsbjfjbcaphwgtd-supabase-co-session", plainSessionKey("https://xwlijvsbjfjbcaphwgtd.supabase.co"))
        assertEquals("sb-xwlijvsbjfjbcaphwgtd-supabase-co-session", plainSessionKey("https://xwlijvsbjfjbcaphwgtd.supabase.co/"))
    }

    @Test
    fun plainSessionMovesToEncrypted() = runTest {
        val old = session("guest")
        plain.put(key, plainJson(old))

        assertEquals(old, manager.loadSessionOrNull())
        assertNull(plain.get(key), "plain copy removed once the encrypted one reads back")
        val stored = assertNotNull(plain.get(ENCRYPTED_KEY))
        assertFalse(stored.contains("refresh-guest"), "the token isn't readable in storage")
        // And it loads from the encrypted copy next time.
        assertEquals(old, manager.loadSessionOrNull())
    }

    @Test
    fun legacyKeyMovesToo() = runTest {
        val old = session("legacy")
        plain.put(LEGACY_PLAIN_SESSION_KEY, plainJson(old))

        assertEquals(old, manager.loadSessionOrNull())
        assertNull(plain.get(LEGACY_PLAIN_SESSION_KEY))
        assertEquals(old, manager.loadSessionOrNull())
    }

    @Test
    fun alreadyEncryptedLoadsAndSaves() = runTest {
        val first = session("one")
        manager.saveSession(first)
        assertNull(plain.get(key))
        assertEquals(first, manager.loadSessionOrNull())

        val refreshed = session("two", expiresAt = 1_800_003_600)
        manager.saveSession(refreshed)
        assertEquals(refreshed, manager.loadSessionOrNull())
        assertNull(plain.get(key))
    }

    @Test
    fun encryptFailureKeepsPlain() = runTest {
        val old = session("guest")
        plain.put(key, plainJson(old))
        cipher.broken = true

        assertEquals(old, manager.loadSessionOrNull())
        assertEquals(plainJson(old), plain.get(key), "plain copy kept when encryption fails")
        assertTrue(logs.isNotEmpty())
        assertTrue(logs.none { "guest" in it }, "logs never carry the token")

        // A refresh while still broken is saved in plain, and still loads.
        val refreshed = session("refreshed", expiresAt = 1_800_003_600)
        manager.saveSession(refreshed)
        assertEquals(refreshed, manager.loadSessionOrNull())

        // Once encryption works again, the session moves over.
        cipher.broken = false
        assertEquals(refreshed, manager.loadSessionOrNull())
        assertNull(plain.get(key))
        assertEquals(refreshed, manager.loadSessionOrNull())
    }

    @Test
    fun saveFallsBackToPlainAndDropsOlderEncryptedCopy() = runTest {
        manager.saveSession(session("old"))
        cipher.broken = true
        val newer = session("new", expiresAt = 1_800_003_600)
        manager.saveSession(newer)
        cipher.broken = false

        assertNull(plain.get(ENCRYPTED_KEY), "the older encrypted copy can't come back")
        assertEquals(newer, manager.loadSessionOrNull())
    }

    @Test
    fun newerPlainCopyWinsOverOlderEncrypted() = runTest {
        manager.saveSession(session("old"))
        val newer = session("new", expiresAt = 1_800_003_600)
        plain.put(key, plainJson(newer))

        assertEquals(newer, manager.loadSessionOrNull())
        assertNull(plain.get(key))
        assertEquals(newer, manager.loadSessionOrNull())
    }

    @Test
    fun interruptedMoveLoadsOnceAndCleansUp() = runTest {
        val s = session("guest")
        manager.saveSession(s)
        plain.put(key, plainJson(s)) // As if the app stopped between the encrypted write and the plain removal.

        assertEquals(s, manager.loadSessionOrNull())
        assertNull(plain.get(key))
    }

    @Test
    fun corruptCiphertextIsNoSession() = runTest {
        plain.put(ENCRYPTED_KEY, "v1:not base64 at all!")
        assertNull(manager.loadSessionOrNull())

        plain.put(ENCRYPTED_KEY, "v1:AAAA")
        assertNull(manager.loadSessionOrNull())

        plain.put(ENCRYPTED_KEY, "something else")
        assertNull(manager.loadSessionOrNull())

        // A new sign-in overwrites it.
        val fresh = session("fresh")
        manager.saveSession(fresh)
        assertEquals(fresh, manager.loadSessionOrNull())
    }

    @Test
    fun keyGoneIsNoSessionAndNoCrash() = runTest {
        manager.saveSession(session("other phone"))
        cipher.key = 0x11 // App data copied to a phone without the Keystore key.
        assertNull(manager.loadSessionOrNull())

        val fresh = session("fresh")
        manager.saveSession(fresh)
        assertEquals(fresh, manager.loadSessionOrNull())
    }

    @Test
    fun keyGoneButPlainStillThereKeepsPlain() = runTest {
        manager.saveSession(session("other phone", expiresAt = 1_900_000_000))
        cipher.key = 0x11
        val old = session("plain")
        plain.put(key, plainJson(old))

        assertEquals(old, manager.loadSessionOrNull())
        assertNull(plain.get(key))
        assertEquals(old, manager.loadSessionOrNull())
    }

    @Test
    fun deleteRemovesBoth() = runTest {
        manager.saveSession(session("one"))
        plain.put(key, plainJson(session("two")))
        plain.put(LEGACY_PLAIN_SESSION_KEY, plainJson(session("three")))

        manager.deleteSession()

        assertNull(plain.get(ENCRYPTED_KEY))
        assertNull(plain.get(key))
        assertNull(plain.get(LEGACY_PLAIN_SESSION_KEY))
        assertNull(manager.loadSessionOrNull())
    }

    @Test
    fun deleteStillClearsPlainWhenEncryptionIsBroken() = runTest {
        cipher.broken = true
        manager.saveSession(session("one"))
        manager.deleteSession()
        assertTrue(plain.values.isEmpty())
        assertNull(manager.loadSessionOrNull())
    }

    @Test
    fun nothingStoredIsNull() = runTest {
        assertNull(manager.loadSessionOrNull())
    }

    private companion object {
        const val ENCRYPTED_KEY = "karte-session-encrypted"
    }
}
