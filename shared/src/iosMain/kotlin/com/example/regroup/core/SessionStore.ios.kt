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
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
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
 * One generic-password Keychain item. Readable after the phone's first unlock since it started, so
 * the session can be refreshed with the screen locked during directions; never moved to another
 * phone by a backup (`ThisDeviceOnly`).
 */
internal class KeychainSlot(private val service: String, private val account: String) : SecretSlot {

    override fun read(): String? = withQuery(kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne) { query ->
        memScoped {
            val result = alloc<CFTypeRefVar>()
            when (val status = SecItemCopyMatching(query, result.ptr)) {
                errSecSuccess -> {
                    val data = CFBridgingRelease(result.value) as? NSData ?: throw KeychainException("read", 0)
                    NSString.create(data, NSUTF8StringEncoding)?.toString() ?: throw KeychainException("read", 0)
                }
                errSecItemNotFound -> null
                else -> throw KeychainException("read", status)
            }
        }
    }

    override fun write(value: String) {
        val data = CFBridgingRetain(value.encodeToByteArray().toNSData())
        try {
            val updated = withQuery { query ->
                withDictionary(listOf(kSecValueData to data, kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)) { changes ->
                    SecItemUpdate(query, changes)
                }
            }
            when (updated) {
                errSecSuccess -> return
                errSecItemNotFound -> {
                    val added = withQuery(kSecValueData to data, kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly) { query ->
                        SecItemAdd(query, null)
                    }
                    if (added != errSecSuccess) throw KeychainException("add", added)
                }
                else -> throw KeychainException("update", updated)
            }
        } finally {
            CFRelease(data)
        }
    }

    override fun delete() {
        val status = withQuery { query -> SecItemDelete(query) }
        if (status != errSecSuccess && status != errSecItemNotFound) throw KeychainException("delete", status)
    }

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
