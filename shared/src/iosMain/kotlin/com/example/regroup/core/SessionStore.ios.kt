@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.example.regroup.core

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSLog
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecDuplicateItem
import platform.Security.errSecInteractionNotAllowed
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/** The sign-in in the Keychain. (The plain settings are only read to move an old session in.) */
internal actual fun platformSecretSlot(settings: KeyValueStore, account: String): SecretSlot =
    KeychainSlot(service = "karte.session", account = account)

internal actual fun logSessionStore(message: String) {
    NSLog("KarteSession: %@", message)
}

/**
 * One generic-password Keychain item, readable after the phone's first unlock since it started
 * (`kSecAttrAccessibleAfterFirstUnlock`), so the session can be refreshed with the screen locked
 * during directions. Like the old `NSUserDefaults` copy, it moves to a new iPhone through an
 * encrypted backup or a phone-to-phone transfer (not through an unencrypted computer backup).
 *
 * Reading before the first unlock gives `errSecInteractionNotAllowed`: thrown as a passing error,
 * so the sign-in waits rather than starting a new guest. Other Keychain errors and unreadable data
 * are [SecretGoneException]: no session, but the item is still never written over (see
 * [EncryptedSessionManager]). Items saved with the earlier `...ThisDeviceOnly` accessibility are
 * found the same way (the query doesn't name the accessibility), and the next write changes it.
 */
internal class KeychainSlot(private val service: String, private val account: String) : SecretSlot {

    override fun read(): String? = withQuery(kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne) { query ->
        memScoped {
            val result = alloc<CFTypeRefVar>()
            when (val status = SecItemCopyMatching(query, result.ptr)) {
                errSecSuccess -> {
                    val data = CFBridgingRelease(result.value) as? NSData ?: throw SecretGoneException("Not data")
                    NSString.create(data, NSUTF8StringEncoding)?.toString() ?: throw SecretGoneException("Not text")
                }
                errSecItemNotFound -> null
                errSecInteractionNotAllowed -> throw KeychainException("read", status) // Not unlocked yet since the phone started.
                else -> throw SecretGoneException("Keychain read failed: $status")
            }
        }
    }

    override fun write(value: String) {
        val data = CFBridgingRetain(value.encodeToByteArray().toNSData())
        try {
            val updated = update(data)
            when (updated) {
                errSecSuccess -> return
                errSecItemNotFound -> {
                    val added = withQuery(kSecValueData to data, kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlock) { query ->
                        SecItemAdd(query, null)
                    }
                    when (added) {
                        errSecSuccess -> return
                        // Added by someone else in between: update it instead, once.
                        errSecDuplicateItem -> update(data).let { if (it != errSecSuccess) throw KeychainException("update", it) }
                        else -> throw KeychainException("add", added)
                    }
                }
                else -> throw KeychainException("update", updated)
            }
        } finally {
            CFRelease(data)
        }
    }

    private fun update(data: CFTypeRef?): Int = withQuery { query ->
        withDictionary(listOf(kSecValueData to data, kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlock)) { changes ->
            SecItemUpdate(query, changes)
        }
    }

    override fun delete() {
        val status = withQuery { query -> SecItemDelete(query) }
        if (status != errSecSuccess && status != errSecItemNotFound) throw KeychainException("delete", status)
    }

    /** Renames the item to the first free `<account>-aside-<n>` account, without reading it. */
    override fun setAside(): Boolean {
        for (asideAccount in asideAccounts) {
            val moved = withQuery { query ->
                val newAccount = CFBridgingRetain(asideAccount)
                try {
                    withDictionary(listOf(kSecAttrAccount to newAccount)) { changes -> SecItemUpdate(query, changes) }
                } finally {
                    CFRelease(newAccount)
                }
            }
            when (moved) {
                errSecSuccess, errSecItemNotFound -> return true
                errSecDuplicateItem -> continue // That one is taken: try the next.
                else -> throw KeychainException("set aside", moved)
            }
        }
        return false
    }

    override fun readAside(): List<Result<String>> =
        asideAccounts.mapNotNull { aside ->
            try {
                KeychainSlot(service, aside).read()?.let { Result.success(it) }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private val asideAccounts: List<String> get() = (1..5).map { "$account-aside-$it" }

    /** Runs [block] with this item's query (class, service, account) plus [extra]. */
    private fun <T> withQuery(vararg extra: Pair<CFStringRef?, CFTypeRef?>, block: (CFDictionaryRef?) -> T): T {
        val serviceRef = CFBridgingRetain(service)
        val accountRef = CFBridgingRetain(account)
        try {
            val entries = listOf(
                kSecClass to kSecClassGenericPassword,
                kSecAttrService to serviceRef,
                kSecAttrAccount to accountRef,
            ) + extra
            return withDictionary(entries, block)
        } finally {
            CFRelease(serviceRef)
            CFRelease(accountRef)
        }
    }

    /** A CFDictionary of [entries] (it retains them) for the length of [block]. */
    private fun <T> withDictionary(entries: List<Pair<CFStringRef?, CFTypeRef?>>, block: (CFDictionaryRef?) -> T): T {
        val dictionary = CFDictionaryCreateMutable(
            null,
            entries.size.convert(),
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )
        try {
            entries.forEach { (key, value) -> CFDictionaryAddValue(dictionary, key, value) }
            return block(dictionary)
        } finally {
            CFRelease(dictionary)
        }
    }
}

/** A Keychain call failed with an OSStatus (only the status is kept: no item data). */
internal class KeychainException(what: String, status: Int) : Exception("Keychain $what failed: $status")

private fun ByteArray.toNSData(): NSData = usePinned { pinned ->
    NSData.create(bytes = pinned.addressOf(0), length = size.convert())
}
