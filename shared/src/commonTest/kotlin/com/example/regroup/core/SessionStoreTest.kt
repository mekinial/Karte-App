package com.example.regroup.core

import io.github.jan.supabase.auth.user.UserInfo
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

    /**
     * XORs with a key byte (a wrong key fails like a bad GCM tag: [SecretGoneException]); [broken]
     * makes every call throw, as a broken Keystore does; [readFails] only decrypting, for now.
     */
    private class FakeCipher(var key: Byte = 0x5A, var broken: Boolean = false, var readFails: Boolean = false) : SessionCipher {
        override fun encrypt(plain: ByteArray): ByteArray = seal(plain)
        override fun decrypt(sealed: ByteArray): ByteArray {
            check(!readFails) { "Keystore busy" }
            val opened = seal(sealed)
            if (opened.firstOrNull() != '{'.code.toByte()) throw SecretGoneException("Bad tag")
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

    private fun session(token: String, expiresAt: Long = 1_800_000_000, userId: String = "guest-a") = UserSession(
        accessToken = "access-$token",
        refreshToken = "refresh-$token",
        providerRefreshToken = null,
        providerToken = null,
        expiresIn = 3600,
        tokenType = "bearer",
        user = Json { ignoreUnknownKeys = true }
            .decodeFromString(UserInfo.serializer(), """{"id":"$userId","aud":"authenticated"}"""),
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

    @Test
    fun temporaryReadFailureIsUnreadableNotEmpty() = runTest {
        val old = session("guest")
        manager.saveSession(old)
        cipher.readFails = true

        assertNull(manager.loadSessionOrNull())
        assertTrue(manager.unreadable, "stored but can't be opened now: not the same as nothing stored")

        cipher.readFails = false
        assertEquals(old, manager.loadSessionOrNull())
        assertFalse(manager.unreadable)
    }

    @Test
    fun goneCopyIsNotUnreadable() = runTest {
        manager.saveSession(session("other phone"))
        cipher.key = 0x11
        assertNull(manager.loadSessionOrNull())
        assertFalse(manager.unreadable, "a copy that can never be read doesn't hold up sign-in")
    }

    @Test
    fun saveOfAnotherAccountAfterAFailedReadKeepsTheOldCopyAside() = runTest {
        val guest = session("guest", userId = "guest-a")
        manager.saveSession(guest)
        cipher.readFails = true
        assertNull(manager.loadSessionOrNull())

        // "Get it back" signs in to another account while the old copy can't be read.
        val other = session("other", expiresAt = 1_800_000_100, userId = "account-b")
        manager.saveSession(other)
        cipher.readFails = false

        val aside = assertNotNull(plain.get(CipherSlot.asidePrefix(ENCRYPTED_KEY) + "1"), "old copy kept aside, not overwritten")
        assertEquals(other, manager.loadSessionOrNull(), "the newer account stays signed in")
        assertEquals(aside, plain.get(CipherSlot.asidePrefix(ENCRYPTED_KEY) + "1"), "never removed by itself")
        assertTrue(logs.none { "guest" in it || "other" in it })
    }

    @Test
    fun setAsideCopyOfTheSameAccountWinsWhenNewer() = runTest {
        manager.saveSession(session("newer", expiresAt = 1_800_003_600))
        cipher.readFails = true
        assertNull(manager.loadSessionOrNull())
        // Meanwhile an older session of the same account is saved (say an in-memory one).
        manager.saveSession(session("older"))
        cipher.readFails = false

        assertEquals(session("newer", expiresAt = 1_800_003_600), manager.loadSessionOrNull())
    }

    @Test
    fun deleteNeverRemovesACopyThatCouldNotBeRead() = runTest {
        manager.saveSession(session("guest"))
        val stored = plain.get(ENCRYPTED_KEY)
        (1..5).forEach { plain.put(CipherSlot.asidePrefix(ENCRYPTED_KEY) + it, "v1:full") }
        cipher.readFails = true
        assertNull(manager.loadSessionOrNull())
        manager.deleteSession() // No room to set it aside: left where it is, never deleted.

        assertEquals(stored, plain.get(ENCRYPTED_KEY))
    }

    @Test
    fun noRoomAsideMeansPlainAndTheCopyStays() = runTest {
        val guest = session("guest")
        manager.saveSession(guest)
        val stored = plain.get(ENCRYPTED_KEY)
        (1..5).forEach { plain.put(CipherSlot.asidePrefix(ENCRYPTED_KEY) + it, "v1:full") }
        cipher.readFails = true
        assertNull(manager.loadSessionOrNull())

        val other = session("other", userId = "account-b")
        manager.saveSession(other)

        assertEquals(stored, plain.get(ENCRYPTED_KEY), "not written over")
        assertEquals(plainJson(other), plain.get(key))
    }

    @Test
    fun writeWorksButReadBackFailsKeepsPlain() = runTest {
        val s = session("guest")
        plain.put(key, plainJson(s))
        cipher.readFails = true

        assertEquals(s, manager.loadSessionOrNull())
        assertEquals(plainJson(s), plain.get(key), "plain copy kept: the encrypted one didn't read back")

        val refreshed = session("refreshed", expiresAt = 1_800_003_600)
        manager.saveSession(refreshed)
        assertEquals(plainJson(refreshed), plain.get(key))
        assertNull(plain.get(ENCRYPTED_KEY), "the unverified encrypted copy isn't left to compete")

        cipher.readFails = false
        assertEquals(refreshed, manager.loadSessionOrNull())
        assertNull(plain.get(key))
    }

    @Test
    fun differentAccountsKeepTheLoserAside() = runTest {
        val encrypted = session("enc", expiresAt = 1_800_000_000, userId = "account-a")
        manager.saveSession(encrypted)
        val plainOne = session("plain", expiresAt = 1_800_003_600, userId = "account-b")
        plain.put(key, plainJson(plainOne))

        assertEquals(plainOne, manager.loadSessionOrNull(), "newer wins")
        assertTrue(logs.any { "different accounts" in it })
        val aside = assertNotNull(plain.get(CipherSlot.asidePrefix(ENCRYPTED_KEY) + "1"), "the other account's copy is kept aside")
        assertEquals(plainOne, manager.loadSessionOrNull())
        assertEquals(aside, plain.get(CipherSlot.asidePrefix(ENCRYPTED_KEY) + "1"))
    }

    @Test
    fun differentAccountsKeepAnOlderPlainCopyAside() = runTest {
        val encrypted = session("enc", expiresAt = 1_800_003_600, userId = "account-a")
        manager.saveSession(encrypted)
        val plainOne = session("plain", expiresAt = 1_800_000_000, userId = "account-b")
        plain.put(key, plainJson(plainOne))

        assertEquals(encrypted, manager.loadSessionOrNull())
        assertNull(plain.get(key))
        assertEquals(plainJson(plainOne), plain.get(PLAIN_ASIDE_PREFIX + "1"))
        // An account set aside never comes back by itself, even once nothing else is stored.
        manager.deleteSession()
        assertNull(manager.loadSessionOrNull())
        assertEquals(plainJson(plainOne), plain.get(PLAIN_ASIDE_PREFIX + "1"))
    }

    // Cloud.signIn's decision (awaitStoredSession), with fakes.

    private class FakeState(var unreadable_: Boolean) : SessionReadState {
        override val unreadable get() = unreadable_
    }

    @Test
    fun nothingStoredLetsANewGuestStart() = runTest {
        var reloads = 0
        assertFalse(awaitStoredSession(FakeState(false), reload = { reloads++; true }, sleep = {}))
        assertEquals(0, reloads)
        assertFalse(awaitStoredSession(null, reload = { true }, sleep = {}))
    }

    @Test
    fun unreadableWaitsAndLoadsOnceItOpens() = runTest {
        val state = FakeState(true)
        var reloads = 0
        val waited = mutableListOf<Long>()
        val loaded = awaitStoredSession(state, reload = { reloads++; reloads == 3 }, sleep = { waited += it })
        assertTrue(loaded)
        assertEquals(3, reloads)
        assertEquals(SIGN_IN_WAITS_MS.take(3), waited)
    }

    @Test
    fun stillUnreadableFailsInsteadOfANewGuest() = runTest {
        val state = FakeState(true)
        var reloads = 0
        val error = kotlin.runCatching { awaitStoredSession(state, reload = { reloads++; false }, sleep = {}) }.exceptionOrNull()
        assertTrue(error is SessionUnreadableException)
        assertEquals("Couldn't open your sign-in. Try again in a moment.", error.message)
        assertEquals(SIGN_IN_WAITS_MS.size, reloads)
        assertTrue(SIGN_IN_WAITS_MS.sum() in 8_000L..12_000L)
    }

    @Test
    fun unreadableThatTurnsOutEmptyLetsAGuestStart() = runTest {
        val state = FakeState(true)
        assertFalse(awaitStoredSession(state, reload = { state.unreadable_ = false; false }, sleep = {}))
    }

    @Test
    fun readFailureThenManagerFeedsTheDecision() = runTest {
        manager.saveSession(session("guest"))
        cipher.readFails = true
        assertNull(manager.loadSessionOrNull())
        var tries = 0
        val loaded = awaitStoredSession(manager, reload = {
            if (++tries == 2) cipher.readFails = false
            manager.loadSessionOrNull() != null
        }, sleep = {})
        assertTrue(loaded, "no new guest: the stored account loads once it opens")
    }

    // Keystore key rules (withKeyRules), with fakes.

    private class Permanent : Exception()

    @Test
    fun keyIsRemadeOnlyOnPermanentErrors() {
        var resets = 0
        var calls = 0
        val result = withKeyRules(isPermanent = { it is Permanent }, mayReset = { true }, reset = { resets++ }, log = {}) {
            if (calls++ == 0) throw Permanent() else "sealed"
        }
        assertEquals("sealed", result)
        assertEquals(1, resets)
    }

    @Test
    fun passingErrorsRetryWithTheSameKeyThenGiveUp() {
        var resets = 0
        var calls = 0
        val once = withKeyRules(isPermanent = { false }, mayReset = { true }, reset = { resets++ }, log = {}) {
            if (calls++ == 0) throw IllegalStateException() else "sealed"
        }
        assertEquals("sealed", once)

        calls = 0
        val failure = kotlin.runCatching {
            withKeyRules(isPermanent = { false }, mayReset = { true }, reset = { resets++ }, log = {}) { calls++; throw IllegalStateException() }
        }
        assertTrue(failure.isFailure)
        assertEquals(2, calls)
        assertEquals(0, resets, "never deleted for a passing error")
    }

    @Test
    fun keyIsKeptWhileACopyIsAside() {
        var resets = 0
        val failure = kotlin.runCatching {
            withKeyRules<String>(isPermanent = { true }, mayReset = { false }, reset = { resets++ }, log = {}) { throw Permanent() }
        }
        assertTrue(failure.exceptionOrNull() is Permanent)
        assertEquals(0, resets)
    }

    // Cloud.signIn's whole decision (resumeStoredSignIn), with fakes for supabase-kt.

    /** Fake supabase-kt around a stored session: [refreshWorks] decides what its background refresh does. */
    private class FakeAuth(var stored: UserSession?, var refreshWorks: Boolean?) {
        var signedInId: String? = null
        var reloads = 0
        var signedOut = true
        suspend fun awaitSignedIn(): String? {
            when (refreshWorks) {
                true -> signedInId = sessionAccount(stored!!)
                false -> signedOut = false // RefreshFailure: no network; it keeps retrying.
                null -> { stored = null; signedOut = true } // 4xx: token revoked, supabase-kt clears the session.
            }
            return signedInId
        }
    }

    private suspend fun FakeAuth.decide(state: SessionReadState? = FakeState(false)): String? = resumeStoredSignIn(
        state = state,
        storedSession = { stored },
        signedOut = { signedOut },
        reload = { reloads++; stored != null },
        awaitSignedIn = { awaitSignedIn() },
        sleep = {},
    )

    @Test
    fun expiredSessionWhoseRefreshFailsMakesNoGuest() = runTest {
        val auth = FakeAuth(stored = session("expired", userId = "guest-a"), refreshWorks = false)
        val error = kotlin.runCatching { auth.decide() }.exceptionOrNull()
        assertTrue(error is SignInNotReadyException, "retryable, not a new guest")
        assertEquals(0, auth.reloads, "supabase-kt retries its own refresh: not imported again")
    }

    @Test
    fun expiredSessionThatRefreshesSignsIn() = runTest {
        val auth = FakeAuth(stored = session("expired", userId = "guest-a"), refreshWorks = true)
        assertEquals("guest-a", auth.decide())
    }

    @Test
    fun signedOutWithASessionStoredImportsItAgain() = runTest {
        val auth = FakeAuth(stored = session("s", userId = "guest-a"), refreshWorks = false)
        var waits = 0
        val id = resumeStoredSignIn(
            state = FakeState(false),
            storedSession = { auth.stored },
            signedOut = { true },
            reload = { auth.reloads++; true },
            awaitSignedIn = { if (++waits == 2) "guest-a" else null },
            sleep = {},
        )
        assertEquals("guest-a", id)
        assertEquals(1, auth.reloads)
    }

    @Test
    fun revokedTokenIsTheOnlyWayToAGuestWithASessionStored() = runTest {
        val auth = FakeAuth(stored = session("revoked", userId = "guest-a"), refreshWorks = null)
        assertNull(auth.decide(), "the server refused the token and supabase-kt removed it: a new guest")
    }

    @Test
    fun nothingStoredMeansAGuest() = runTest {
        val auth = FakeAuth(stored = null, refreshWorks = true)
        assertNull(auth.decide())
    }

    @Test
    fun unreadableAndNothingElseIsNeverAGuest() = runTest {
        val auth = FakeAuth(stored = null, refreshWorks = true)
        val error = kotlin.runCatching { auth.decide(FakeState(true)) }.exceptionOrNull()
        assertTrue(error is SessionUnreadableException)
    }

    @Test
    fun signOutWhileUnreadableSetsTheCopyAsideForGood() = runTest {
        manager.saveSession(session("guest"))
        cipher.readFails = true
        assertNull(manager.loadSessionOrNull())
        manager.deleteSession()
        cipher.readFails = false

        assertNull(plain.get(ENCRYPTED_KEY))
        assertNotNull(plain.get(CipherSlot.asidePrefix(ENCRYPTED_KEY) + "1"), "kept aside, not deleted")
        assertNull(manager.loadSessionOrNull(), "not signed in again after signing out")
        assertFalse(manager.unreadable)
    }

    @Test
    fun keychainOnlyNotFoundIsNothingStored() {
        assertEquals(KeychainRead.FOUND, keychainRead(0))
        assertEquals(KeychainRead.NOTHING, keychainRead(-25300)) // errSecItemNotFound
        assertEquals(KeychainRead.MAY_OPEN_LATER, keychainRead(-25308)) // errSecInteractionNotAllowed
        assertEquals(KeychainRead.MAY_OPEN_LATER, keychainRead(-25291)) // errSecNotAvailable
        assertEquals(KeychainRead.MAY_OPEN_LATER, keychainRead(-34018)) // errSecMissingEntitlement
        assertEquals(KeychainRead.MAY_OPEN_LATER, keychainRead(-50)) // errSecParam
    }

    private fun jwt(sub: String): String {
        val payload = kotlin.io.encoding.Base64.UrlSafe.withPadding(kotlin.io.encoding.Base64.PaddingOption.ABSENT)
            .encode("""{"sub":"$sub","role":"authenticated"}""".encodeToByteArray())
        return "eyJhbGciOiJIUzI1NiJ9.$payload.sig"
    }

    private fun userlessSession(sub: String, expiresAt: Long) = session("x", expiresAt).copy(user = null, accessToken = jwt(sub))

    @Test
    fun accountsWithoutUsersAreToldApartByTheTokenSubject() = runTest {
        assertEquals("account-a", sessionAccount(userlessSession("account-a", 1)))
        assertEquals("guest-a", sessionAccount(session("x")), "the user's id first")

        manager.saveSession(userlessSession("account-a", 1_800_000_000))
        plain.put(key, plainJson(userlessSession("account-b", 1_800_003_600)))
        assertEquals(userlessSession("account-b", 1_800_003_600), manager.loadSessionOrNull())
        assertTrue(logs.any { "different accounts" in it })
        assertNotNull(plain.get(CipherSlot.asidePrefix(ENCRYPTED_KEY) + "1"))
    }

    private companion object {
        const val ENCRYPTED_KEY = "karte-session-encrypted"
    }
}
