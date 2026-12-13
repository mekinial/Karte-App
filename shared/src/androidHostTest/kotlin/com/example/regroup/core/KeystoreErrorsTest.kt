package com.example.regroup.core

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which Keystore errors let the key be deleted and made again (KeystoreCipher). */
class KeystoreErrorsTest {
    @Test
    fun onlyKeysThatCanNeverWorkAgainArePermanent() {
        assertTrue(isPermanentKeyError(UnrecoverableKeyException()))
        assertTrue(isPermanentKeyError(KeyPermanentlyInvalidatedException()))
        assertTrue(isPermanentKeyError(ProviderException(UnrecoverableKeyException())), "wrapped by the provider")

        assertFalse(isPermanentKeyError(KeyStoreException()))
        assertFalse(isPermanentKeyError(ProviderException()))
        assertFalse(isPermanentKeyError(IllegalStateException()))
    }
}
