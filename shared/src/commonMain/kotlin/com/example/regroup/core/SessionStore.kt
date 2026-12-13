package com.example.regroup.core

import com.russhwolf.settings.Settings
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds

/**
 * Where the sign-in (the Supabase session: access and refresh tokens) is kept on the phone:
 * encrypted, with a key in the Android Keystore, or in the iPhone Keychain.
 *
 * supabase-kt's own default kept it as plain JSON in the app's settings (Android: the
 * `<package>_preferences` SharedPreferences; iPhone: `NSUserDefaults.standardUserDefaults`), under
 * [plainSessionKey]. Most drivers are guests with no email, so losing that session loses the
 * account for good: the plain copy is only removed once the encrypted copy reads back the same, and
 * if encryption fails on a phone the session stays in the plain store and the app keeps working.
 */
internal fun rememberedSessionManager(supabaseUrl: String): SessionManager {
    // The same settings store supabase-kt's default session manager used (multiplatform-settings).
    val settings = SettingsKeyValue(Settings())
    val key = plainSessionKey(supabaseUrl)
    return EncryptedSessionManager(
        secure = platformSecretSlot(settings, key),
        plain = settings,
        plainKeys = listOf(key, LEGACY_PLAIN_SESSION_KEY),
        log = ::logSessionStore,
    )
}

/**
 * supabase-kt 3.x's key for the session in the plain settings: `sb-<host, / and . as ->-session`.
 * The client keeps its URL without the scheme (it splits on `//`), and the key is made from that.
 */
internal fun plainSessionKey(supabaseUrl: String): String =
    "sb-" + supabaseUrl.split("//").last().removeSuffix("/").replace('/', '-').replace('.', '-') + "-session"

/** The key supabase-kt used before 3.0's per-project key (its own default still moves it on). */
internal const val LEGACY_PLAIN_SESSION_KEY = "session"

/** Where a plain session of another account is kept aside (numbered from 1). */
internal const val PLAIN_ASIDE_PREFIX = "karte-session-plain-aside-"

/** The encrypted session's slot on this platform: the Keystore-encrypted settings entry or the Keychain. */
internal expect fun platformSecretSlot(settings: KeyValueStore, account: String): SecretSlot

/** Writes a line to the platform log. Never given a token: only what failed and the error's type. */
internal expect fun logSessionStore(message: String)

/** Named strings: the app's plain settings. */
internal interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

internal class SettingsKeyValue(private val settings: Settings) : KeyValueStore {
    override fun get(key: String): String? = settings.getStringOrNull(key)
    override fun put(key: String, value: String) = settings.putString(key, value)
    override fun remove(key: String) = settings.remove(key)
}

/**
 * Numbered entries `<prefix>1` to `<prefix>[max]` in [store], for copies kept aside. Nothing here
 * removes them: a copy set aside stays until someone removes it by hand.
 */
internal class AsideKeys(private val store: KeyValueStore, private val prefix: String, private val max: Int = 5) {
    val keys: List<String> get() = (1..max).map { "$prefix$it" }

    /** Puts [value] in the first free entry; false when all are taken. */
    fun add(value: String): Boolean {
        val free = keys.firstOrNull { store.get(it) == null } ?: return false
        store.put(free, value)
        return true
    }

    fun values(): List<String> = keys.mapNotNull { store.get(it) }

    fun isEmpty(): Boolean = keys.all { store.get(it) == null }
}

/** What's stored can never be read (its key is gone, it's corrupt): treat it as no session. */
internal class SecretGoneException(what: String, cause: Throwable? = null) : Exception(what, cause)

/**
 * One protected string. [read] gives null when nothing is kept, throws [SecretGoneException] when
 * what's kept can never be read, and throws anything else when it can't be read right now (a
 * Keystore hiccup after a reboot, an iPhone not yet unlocked since it started).
 */
internal interface SecretSlot {
    fun read(): String?
    fun write(value: String)
    fun delete()

    /**
     * Moves what's stored, without reading it, to a free side slot that nothing removes by
     * itself. True when moved (or nothing was stored); false when there's no room or it failed.
     */
    fun setAside(): Boolean

    /** Each copy set aside: its text, or the error reading it (as [read] throws). */
    fun readAside(): List<Result<String>>
}

/** Seals and opens bytes (Android: AES-GCM with a Keystore key). Throws when it can't. */
internal interface SessionCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/** A [SecretSlot] kept encrypted in the plain settings under [key], as Base64 after a version mark. */
internal class CipherSlot(
    private val store: KeyValueStore,
    private val key: String,
    private val cipher: SessionCipher,
) : SecretSlot {
    private val aside = AsideKeys(store, asidePrefix(key))

    override fun read(): String? = store.get(key)?.let(::open)

    override fun write(value: String) = store.put(key, VERSION + Base64.encode(cipher.encrypt(value.encodeToByteArray())))

    override fun delete() = store.remove(key)

    override fun setAside(): Boolean {
        val stored = store.get(key) ?: return true
        if (!aside.add(stored)) return false
        store.remove(key)
        return true
    }

    override fun readAside(): List<Result<String>> = aside.values().map { runCatching { open(it) } }

    private fun open(stored: String): String {
        if (!stored.startsWith(VERSION)) throw SecretGoneException("Unknown format")
        val sealed = try {
            Base64.decode(stored.removePrefix(VERSION))
        } catch (e: IllegalArgumentException) {
            throw SecretGoneException("Not Base64", e)
        }
        val opened = cipher.decrypt(sealed)
        return try {
            opened.decodeToString(throwOnInvalidSequence = true)
        } catch (e: CharacterCodingException) {
            throw SecretGoneException("Not text", e)
        }
    }

    companion object {
        private const val VERSION = "v1:"

        /** Where [CipherSlot] keeps encrypted copies set aside: `<key>-unreadable-<n>`. */
        fun asidePrefix(key: String) = "$key-unreadable-"
    }
}

/**
 * Runs [block] (an encryption with the Keystore key) with the key's error rules: on a permanent
 * error ([isPermanent]: the key was invalidated or can't be recovered) the key is deleted ([reset])
 * and [block] tried once with a new one, but only when [mayReset] (never while a copy that can't
 * be read is kept aside, which the old key might still open). Any other error is tried once more
 * with the same key; if that fails too it is thrown, and the caller keeps the session in plain
 * storage. Nothing is deleted then.
 */
internal fun <T> withKeyRules(
    isPermanent: (Exception) -> Boolean,
    mayReset: () -> Boolean,
    reset: () -> Unit,
    log: (String) -> Unit,
    block: () -> T,
): T =
    try {
        block()
    } catch (e: Exception) {
        if (isPermanent(e)) {
            if (!mayReset()) {
                log("Keystore key unusable (${e::class.simpleName}) but kept for a sign-in set aside: staying on plain storage")
                throw e
            }
            log("Keystore key unusable (${e::class.simpleName}); making a new one")
            reset()
        } else {
            log("Keystore error (${e::class.simpleName}); trying again")
        }
        block()
    }

/** Whether the sign-in stored on this phone is there but can't be opened right now. */
internal interface SessionReadState {
    /** True after a load that found no usable session but a stored copy that may open later. */
    val unreadable: Boolean
}

/** A sign-in is stored on this phone but couldn't be opened: try again shortly, never start a new guest. */
class SessionUnreadableException : Exception(SESSION_UNREADABLE) {
    companion object {
        const val SESSION_UNREADABLE = "Couldn't open your sign-in. Try again in a moment."
    }
}

/** How long [awaitStoredSession] waits before each new try: about 10 s in all. */
internal val SIGN_IN_WAITS_MS = listOf(1_000L, 2_000L, 3_000L, 4_000L)

/**
 * Before starting a new guest account (supabase-kt found no session): if the stored sign-in is only
 * unreadable for now ([SessionReadState.unreadable]), loads it again ([reload], true when a session
 * loaded) a few times. True: it loaded. False: nothing is stored, so a new guest is fine.
 * Throws [SessionUnreadableException] when it still can't be opened, so no new guest replaces it.
 */
internal suspend fun awaitStoredSession(
    state: SessionReadState?,
    reload: suspend () -> Boolean,
    waits: List<Long> = SIGN_IN_WAITS_MS,
    sleep: suspend (Long) -> Unit = { delay(it) },
): Boolean {
    if (state == null || !state.unreadable) return false
    for (wait in waits) {
        sleep(wait)
        if (reload()) return true
        if (!state.unreadable) return false
    }
    throw SessionUnreadableException()
}

/**
 * A sign-in is stored but supabase-kt hasn't brought it back yet (its refresh failed, usually for
 * want of a network after the token expired): try again later, never start a new guest. Shown as
 * "offline" by [MeetStore.connect], which retries by itself.
 */
class SignInNotReadyException : Exception("The stored sign-in couldn't be refreshed yet")

/**
 * [Cloud.signIn]'s decision once supabase-kt has no signed-in user: brings back the session stored
 * on this phone if there is one, and only says "start a new guest" (null) when nothing at all is
 * stored and nothing is unreadable.
 *
 * - [state] unreadable: waits for it ([awaitStoredSession]); still unreadable throws [SessionUnreadableException].
 * - [storedSession] (the session manager's load) gives a session: [awaitSignedIn] waits a while for
 *   supabase-kt to be signed in (an expired session is imported by refreshing it in the background,
 *   with the status NotAuthenticated meanwhile) and gives the user id. If it isn't, and supabase-kt
 *   is still signed out ([signedOut], not RefreshFailure, which retries by itself) with the session
 *   still stored, it is imported again ([reload]) and waited for once more.
 * - Not signed in by then: if the stored session is gone meanwhile, supabase-kt removed it because
 *   the server refused its refresh token (revoked or reused: the account can't be signed in to
 *   again), so a new guest is fine. Otherwise throws [SignInNotReadyException].
 */
internal suspend fun resumeStoredSignIn(
    state: SessionReadState?,
    storedSession: suspend () -> UserSession?,
    signedOut: () -> Boolean,
    reload: suspend () -> Boolean,
    awaitSignedIn: suspend () -> String?,
    waits: List<Long> = SIGN_IN_WAITS_MS,
    sleep: suspend (Long) -> Unit = { delay(it) },
): String? {
    awaitStoredSession(state, reload, waits, sleep)
    if (storedSession() == null) {
        if (state?.unreadable == true) throw SessionUnreadableException()
        return null
    }
    // Usually supabase-kt is refreshing it already (an expired session is imported by refreshing it).
    awaitSignedIn()?.let { return it }
    // Signed out with a session still stored, so no refresh is running: import it again, once.
    if (signedOut() && storedSession() != null) {
        reload()
        awaitSignedIn()?.let { return it }
    }
    if (storedSession() == null && state?.unreadable != true) return null
    throw SignInNotReadyException()
}

/**
 * The Keychain's answer to reading the sign-in: only `errSecItemNotFound` (-25300) is "nothing
 * stored". Every other failure (not unlocked yet, `errSecNotAvailable`, missing entitlement -34018,
 * ...) may clear up later, so it never counts as no session.
 */
internal enum class KeychainRead { FOUND, NOTHING, MAY_OPEN_LATER }

internal fun keychainRead(status: Int): KeychainRead = when (status) {
    0 -> KeychainRead.FOUND // errSecSuccess
    -25300 -> KeychainRead.NOTHING // errSecItemNotFound
    else -> KeychainRead.MAY_OPEN_LATER
}

/** The account a session is for: its user's id, or the access token's subject when the user isn't kept. */
internal fun sessionAccount(session: UserSession): String? = session.user?.id ?: jwtSubject(session.accessToken)

private fun jwtSubject(token: String): String? = try {
    val payload = token.split('.').getOrNull(1) ?: return null
    val text = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(payload).decodeToString()
    Json.parseToJsonElement(text).jsonObject["sub"]?.jsonPrimitive?.contentOrNull
} catch (e: Exception) {
    null
}

/**
 * supabase-kt's [SessionManager], storing the same `UserSession` JSON in [secure], and moving a
 * session found in the [plain] store (under any of [plainKeys], newest key first) into it.
 *
 * - Load: reads the encrypted copy, the plain one and any copies set aside. The newer (later
 *   `expiresAt`) of the encrypted and plain copies wins; a copy set aside wins only over an older
 *   copy of the same account (`user.id`). A plain winner is written to
 *   [secure], read back, and only then removed from [plain]. When the two copies are of different
 *   accounts, that's logged and the losing one kept aside, never removed.
 * - A copy that can't be read is never overwritten or removed: before the first write after that
 *   it is set aside ([SecretSlot.setAside]); if it can't be, the session goes to [plain] instead.
 *   If it may open later (not [SecretGoneException]) and nothing else is stored, [unreadable] says
 *   so, and [Cloud.signIn] waits instead of starting a new guest. One that can never be read
 *   (key gone after app data was copied to another phone, corrupt data) counts as no session.
 * - Save: to [secure], read back; then the plain copies are removed. If that fails, the session is
 *   written to [plain] instead (and the encrypted copy removed, so an older one can't win later).
 * - Delete (sign-out): removes the encrypted copy and the plain ones. An encrypted copy that couldn't
 *   be read here is set aside instead, so it can't come back as the signed-in account later.
 * - Accounts are compared by `user.id`, or the access token's subject when a copy has no user.
 */
internal class EncryptedSessionManager(
    private val secure: SecretSlot,
    private val plain: KeyValueStore,
    private val plainKeys: List<String>,
    private val log: (String) -> Unit,
) : SessionManager, SessionReadState {
    private val mutex = Mutex()
    private val plainAside = AsideKeys(plain, PLAIN_ASIDE_PREFIX)
    private val json = Json {
        encodeDefaults = true // As supabase-kt's own session manager writes it.
        ignoreUnknownKeys = true
    }

    /** The encrypted copy failed to read in this process and is still where it was: don't write over it. */
    private var mainUnreadHere = false

    @Volatile
    override var unreadable: Boolean = false
        private set

    override suspend fun saveSession(session: UserSession): Unit = locked {
        val text = json.encodeToString(UserSession.serializer(), session)
        if (writeMain(text)) {
            removePlain(plainKeys)
        } else {
            // writeMain already removed what it wrote, or left alone a copy that couldn't be read.
            plain.put(plainKeys.first(), text)
        }
        unreadable = false
    }

    /** Throws when there's no session, as supabase-kt's own does (Auth catches it as "no session"). */
    override suspend fun loadSession(): UserSession = loadSessionOrNull() ?: error("No session stored")

    override suspend fun loadSessionOrNull(): UserSession? = locked { load() }

    override suspend fun deleteSession(): Unit = locked {
        if (!mainUnreadHere) {
            attempt("remove the encrypted sign-in") { secure.delete() }
        } else if (attempt("set the unreadable sign-in aside") { secure.setAside() } == true) {
            // Signed out: a copy that couldn't be read here is kept aside (never brought back by itself), not left to return.
            mainUnreadHere = false
        } else {
            log("Couldn't set aside an encrypted sign-in that couldn't be read: left in place")
        }
        plainKeys.forEach { plain.remove(it) }
        unreadable = false
    }

    private class Copy(val text: String, val session: UserSession, val from: From)

    private enum class From { MAIN, PLAIN, ASIDE }

    private fun load(): UserSession? {
        var mayOpenLater = false

        val main: Copy? = try {
            val text = secure.read()
            val session = text?.let { decode(it, "encrypted") }
            // Stored but not a session (shouldn't happen): kept like one that can't be read.
            mainUnreadHere = text != null && session == null
            session?.let { Copy(text, it, From.MAIN) }
        } catch (e: Exception) {
            log("Couldn't read the encrypted sign-in: ${e::class.simpleName}")
            mainUnreadHere = true
            if (e !is SecretGoneException) mayOpenLater = true
            null
        }

        val plainKey = plainKeys.firstOrNull { plain.get(it) != null }
        val plainCopy = plainKey?.let { key ->
            plain.get(key)?.let { t -> decode(t, "plain")?.let { Copy(t, it, From.PLAIN) } }
        }

        val asides = buildList {
            (attempt("read the sign-ins set aside") { secure.readAside() } ?: emptyList()).forEach { result ->
                result.onSuccess { t -> decode(t, "set-aside")?.let { add(Copy(t, it, From.ASIDE)) } }
            }
            plainAside.values().forEach { t -> decode(t, "set-aside")?.let { add(Copy(t, it, From.ASIDE)) } }
        }

        // The encrypted copy against the plain one.
        var best: Copy? = listOfNotNull(main, plainCopy).maxByOrNull { it.session.expiresAt }
        val loser = listOfNotNull(main, plainCopy).firstOrNull { it !== best }
        val accountsDiffer = loser != null && best != null && !sameAccount(loser.session, best.session)
        if (accountsDiffer) log("The encrypted and plain sign-ins are of different accounts: keeping the older one aside")

        // A copy set aside wins only over an older copy of its own account (never brings back an
        // account by itself, say after signing out).
        asides.forEach { copy ->
            val current = best
            if (current != null && sameAccount(copy.session, current.session) && copy.session.expiresAt > current.session.expiresAt) {
                best = copy
            }
        }
        val chosen = best
        unreadable = chosen == null && mayOpenLater
        if (chosen == null) return null

        // Keep the losing account's copy aside before anything is written over it.
        if (accountsDiffer && loser.from == From.PLAIN && plainKey != null) {
            if (plainAside.add(loser.text)) attempt("move the plain sign-in aside") { plain.remove(plainKey) }
        }
        if (main != null && !sameAccount(main.session, chosen.session) && chosen.from != From.MAIN) {
            if (attempt("set the encrypted sign-in aside") { secure.setAside() } != true) {
                // Can't keep it aside: leave it, and keep the winner in plain storage.
                mainUnreadHere = true
            }
        }

        when (chosen.from) {
            From.MAIN -> if (plainKey != null && plainCopy != null && sameAccount(plainCopy.session, chosen.session)) {
                // The plain copy is the same or older (a move that stopped before removing it).
                removePlain(listOf(plainKey))
            }
            From.PLAIN, From.ASIDE -> {
                if (writeMain(chosen.text)) {
                    if (plainKey != null && plainCopy != null && sameAccount(plainCopy.session, chosen.session)) {
                        removePlain(listOf(plainKey))
                    }
                } else {
                    log("Sign-in kept in plain storage: encryption isn't working on this phone")
                    // A copy set aside only counts next to its own account's copy: keep one in plain.
                    if (chosen.from == From.ASIDE) plain.put(plainKeys.first(), chosen.text)
                }
            }
        }
        return chosen.session
    }

    /**
     * Writes [text] to [secure] and reads it back: true only when the read gives the same. A copy
     * that couldn't be read here is set aside first; if it can't be, nothing is written.
     */
    private fun writeMain(text: String): Boolean {
        if (mainUnreadHere) {
            if (attempt("set the unreadable sign-in aside") { secure.setAside() } != true) {
                log("Not writing over an encrypted sign-in that couldn't be read")
                return false
            }
            mainUnreadHere = false
        }
        val verified = attempt("encrypt the sign-in") {
            secure.write(text)
            secure.read() == text
        } == true
        // Written but not read back: the caller keeps the session elsewhere, so don't leave this to compete.
        if (!verified) attempt("remove the unverified encrypted sign-in") { secure.delete() }
        return verified
    }

    private fun removePlain(keys: List<String>) {
        keys.forEach { key -> attempt("remove the plain sign-in") { plain.remove(key) } }
    }

    private fun sameAccount(a: UserSession, b: UserSession): Boolean = sessionAccount(a) == sessionAccount(b)

    private fun decode(text: String, where: String): UserSession? =
        attempt("read the $where sign-in") { json.decodeFromString(UserSession.serializer(), text) }

    /** Runs [block]; on failure logs what failed and the error's type (never its message, which may quote the token). */
    private inline fun <T> attempt(what: String, block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            log("Couldn't $what: ${e::class.simpleName}")
            null
        }

    // Keystore and Keychain calls block, so they run off the main thread, one at a time.
    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(Dispatchers.Default) { block() } }
}

/** How long [storedSignIn] waits for supabase-kt to finish bringing back a stored session. */
private val SIGNED_IN_WAIT = 10.seconds

/**
 * [resumeStoredSignIn] for this client's [Auth]: the user id of the stored session once supabase-kt
 * is signed in with it, or null when nothing is stored (a new guest is fine).
 */
internal suspend fun Auth.storedSignIn(): String? {
    val manager = config.sessionManager
    return resumeStoredSignIn(
        state = manager as? SessionReadState,
        storedSession = { manager?.loadSessionOrNull() },
        signedOut = { sessionStatus.value is SessionStatus.NotAuthenticated },
        reload = { loadFromStorage() },
        awaitSignedIn = {
            withTimeoutOrNull(SIGNED_IN_WAIT) { sessionStatus.first { it is SessionStatus.Authenticated } }
                ?.let { currentUserOrNull()?.id ?: retrieveUserForCurrentSession(updateSession = true).id }
        },
    )
}
