package com.example.regroup.core

import com.russhwolf.settings.Settings
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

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

/** One protected string. [read] gives null when nothing is kept; anything that goes wrong throws. */
internal interface SecretSlot {
    fun read(): String?
    fun write(value: String)
    fun delete()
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
    override fun read(): String? {
        val stored = store.get(key) ?: return null
        require(stored.startsWith(VERSION)) { "Unknown format" }
        return cipher.decrypt(Base64.decode(stored.removePrefix(VERSION))).decodeToString(throwOnInvalidSequence = true)
    }

    override fun write(value: String) = store.put(key, VERSION + Base64.encode(cipher.encrypt(value.encodeToByteArray())))

    override fun delete() = store.remove(key)

    private companion object {
        const val VERSION = "v1:"
    }
}

/**
 * supabase-kt's [SessionManager], storing the same `UserSession` JSON in [secure], and moving a
 * session found in the [plain] store (under any of [plainKeys], newest key first) into it.
 *
 * - Load: reads both. If only the plain one is there, or it is newer (a later `expiresAt`), it is
 *   written to [secure], read back, and only removed from [plain] once that read gives the same.
 *   An encrypted copy that can't be read (key gone after app data was copied to another phone,
 *   corrupt data) counts as no session; it is never a crash.
 * - Save: to [secure], read back; then the plain copies are removed. If that fails, the session is
 *   written to [plain] instead (and the encrypted copy removed, so an older one can't win later).
 * - Delete: removes both.
 */
internal class EncryptedSessionManager(
    private val secure: SecretSlot,
    private val plain: KeyValueStore,
    private val plainKeys: List<String>,
    private val log: (String) -> Unit,
) : SessionManager {
    private val mutex = Mutex()
    private val json = Json {
        encodeDefaults = true // As supabase-kt's own session manager writes it.
        ignoreUnknownKeys = true
    }

    override suspend fun saveSession(session: UserSession): Unit = locked {
        val text = json.encodeToString(UserSession.serializer(), session)
        if (writeSecure(text)) {
            removePlain(plainKeys)
        } else {
            plain.put(plainKeys.first(), text)
            attempt("remove the older encrypted sign-in") { secure.delete() }
        }
    }

    /** As supabase-kt's own: throws when there's no session. (Auth itself calls [loadSessionOrNull].) */
    override suspend fun loadSession(): UserSession = loadSessionOrNull() ?: error("No session stored")

    override suspend fun loadSessionOrNull(): UserSession? = locked {
        val fromSecure = attempt("read the encrypted sign-in") { secure.read() }
            ?.let { decode(it, "encrypted") }
        val (plainKey, plainText) = plainKeys.firstNotNullOfOrNull { key -> plain.get(key)?.let { key to it } }
            ?: (null to null)
        val fromPlain = plainText?.let { decode(it, "plain") }
        when {
            fromPlain == null || plainKey == null -> fromSecure
            fromSecure != null && fromSecure.expiresAt >= fromPlain.expiresAt -> {
                // The plain copy is the same or older (a move that stopped before removing it).
                removePlain(listOf(plainKey))
                fromSecure
            }
            else -> {
                if (writeSecure(plainText)) removePlain(listOf(plainKey))
                else log("Sign-in kept in plain storage: encryption isn't working on this phone")
                fromPlain
            }
        }
    }

    override suspend fun deleteSession(): Unit = locked {
        attempt("remove the encrypted sign-in") { secure.delete() }
        plainKeys.forEach { plain.remove(it) }
    }

    /** Writes [text] to [secure] and reads it back: true only when the read gives the same. */
    private fun writeSecure(text: String): Boolean =
        attempt("encrypt the sign-in") {
            secure.write(text)
            secure.read() == text
        } == true

    private fun removePlain(keys: List<String>) {
        keys.forEach { key -> attempt("remove the plain sign-in") { plain.remove(key) } }
    }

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
