package com.example.regroup.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The sign-in, AES-GCM encrypted with a Keystore key, in the app's own SharedPreferences. */
internal actual fun platformSecretSlot(settings: KeyValueStore, account: String): SecretSlot =
    CipherSlot(settings, "karte-session-encrypted", KeystoreCipher(KEY_ALIAS))

internal actual fun logSessionStore(message: String) {
    Log.w("KarteSession", message)
}

private const val KEY_ALIAS = "karte_session_key"

/**
 * AES-256-GCM with a key that never leaves the Android Keystore. Sealed bytes are the IV's length,
 * the IV, then the ciphertext and tag. The key doesn't need the screen unlocked, so the session can
 * be refreshed during a screen-off drive.
 *
 * Keystore keys are not backed up or copied: on a phone where the key is missing, [decrypt] throws
 * (read as no session) and the next [encrypt] makes a new key.
 */
internal class KeystoreCipher(private val alias: String) : SessionCipher {

    override fun encrypt(plain: ByteArray): ByteArray =
        try {
            seal(plain, key(create = true))
        } catch (e: GeneralSecurityException) {
            retryWithNewKey(plain, e)
        } catch (e: RuntimeException) {
            // Some phones' Keystores throw ProviderException or IllegalStateException instead.
            retryWithNewKey(plain, e)
        }

    override fun decrypt(sealed: ByteArray): ByteArray {
        val key = key(create = false) ?: throw GeneralSecurityException("No key")
        val ivLength = sealed.firstOrNull()?.toInt() ?: throw GeneralSecurityException("Empty")
        if (ivLength !in 12..16 || sealed.size < 1 + ivLength + TAG_BYTES) throw GeneralSecurityException("Too short")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, sealed, 1, ivLength))
        cipher.updateAAD(AAD)
        return cipher.doFinal(sealed, 1 + ivLength, sealed.size - 1 - ivLength)
    }

    /**
     * A key that can't encrypt is no use for anything stored with it either. Encrypting always has
     * the newest session in hand, so starting again with a new key loses nothing; if that fails
     * too, the caller keeps the session in plain storage.
     */
    private fun retryWithNewKey(plain: ByteArray, first: Exception): ByteArray {
        logSessionStore("Keystore key unusable (${first::class.simpleName}); making a new one")
        keyStore().deleteEntry(alias)
        return seal(plain, key(create = true))
    }

    private fun seal(plain: ByteArray, key: SecretKey?): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key ?: throw GeneralSecurityException("No key"))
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
