package com.example.regroup.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The sign-in, AES-GCM encrypted with a Keystore key, in the app's own SharedPreferences. */
internal actual fun platformSecretSlot(settings: KeyValueStore, account: String): SecretSlot {
    val aside = AsideKeys(settings, CipherSlot.asidePrefix(ENCRYPTED_KEY))
    // The key is never replaced while a copy it may still open is kept aside.
    return CipherSlot(settings, ENCRYPTED_KEY, KeystoreCipher(KEY_ALIAS, mayResetKey = aside::isEmpty))
}

internal actual fun logSessionStore(message: String) {
    Log.w("KarteSession", message)
}

private const val ENCRYPTED_KEY = "karte-session-encrypted"
private const val KEY_ALIAS = "karte_session_key"

/**
 * Keystore errors that mean the key itself can never work again (invalidated, can't be recovered),
 * as opposed to the passing errors some phones' Keystores give (after a reboot, while busy).
 */
internal fun isPermanentKeyError(e: Throwable): Boolean =
    generateSequence(e) { it.cause }.take(5).any { it is KeyPermanentlyInvalidatedException || it is UnrecoverableKeyException }

/**
 * AES-256-GCM with a key that never leaves the Android Keystore. Sealed bytes are the IV's length,
 * the IV, then the ciphertext and tag. The key doesn't need the screen unlocked, so the session can
 * be refreshed during a screen-off drive.
 *
 * Keystore keys are not backed up or copied: on a phone where the key is missing, [decrypt] throws
 * [SecretGoneException] (read as no session) and the next [encrypt] makes a new key. The key is only
 * deleted and made again on a permanent error ([isPermanentKeyError]) and only when [mayResetKey];
 * any other error is tried once more, then left to the caller, who keeps the session in plain storage.
 */
internal class KeystoreCipher(
    private val alias: String,
    private val mayResetKey: () -> Boolean,
) : SessionCipher {

    override fun encrypt(plain: ByteArray): ByteArray = withKeyRules(
        isPermanent = ::isPermanentKeyError,
        mayReset = mayResetKey,
        reset = { keyStore().deleteEntry(alias) },
        log = ::logSessionStore,
    ) { seal(plain, key(create = true) ?: throw GeneralSecurityException("No key")) }

    override fun decrypt(sealed: ByteArray): ByteArray {
        val ivLength = sealed.firstOrNull()?.toInt() ?: throw SecretGoneException("Empty")
        if (ivLength !in 12..16 || sealed.size < 1 + ivLength + TAG_BYTES) throw SecretGoneException("Too short")
        try {
            val key = key(create = false) ?: throw SecretGoneException("No key")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, sealed, 1, ivLength))
            cipher.updateAAD(AAD)
            return cipher.doFinal(sealed, 1 + ivLength, sealed.size - 1 - ivLength)
        } catch (e: SecretGoneException) {
            throw e
        } catch (e: AEADBadTagException) {
            throw SecretGoneException("Doesn't open with this key", e) // Corrupt, or sealed with another key.
        } catch (e: Exception) {
            // Some Keystores wrap their errors in ProviderException or IllegalStateException.
            if (isPermanentKeyError(e)) throw SecretGoneException("Key unusable", e)
            throw e // Maybe only for now.
        }
    }

    private fun seal(plain: ByteArray, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(AAD)
        val sealed = cipher.doFinal(plain)
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + sealed
    }

    private fun key(create: Boolean): SecretKey? {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BYTES = 16
        val AAD = "karte-session-v1".encodeToByteArray()
    }
}
