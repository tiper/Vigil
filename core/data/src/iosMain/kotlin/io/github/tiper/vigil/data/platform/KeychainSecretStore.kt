@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.tiper.vigil.data.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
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

internal actual fun createSecretStore(fallback: KeyValueStore): SecretStore = KeychainSecretStore()

/** Generic-password items in the iOS Keychain, readable after first unlock and never synced. */
private class KeychainSecretStore : SecretStore {

    override suspend fun read(key: String): String? = memScoped {
        val query = query(key)
        CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        if (status != errSecSuccess) return null
        val data = CFBridgingRelease(result.value) as? NSData ?: return null
        NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
    }

    /** A device not unlocked since it started up keeps its keychain closed. */
    override suspend fun isMissing(key: String): Boolean {
        val query = query(key)
        val status = SecItemCopyMatching(query, null)
        CFRelease(query)
        return status == errSecItemNotFound
    }

    override suspend fun write(key: String, value: String) {
        val query = query(key)
        val new = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)!!
        val data = NSString.create(string = value).dataUsingEncoding(NSUTF8StringEncoding)
        new.put(kSecValueData, data)
        CFDictionaryAddValue(new, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        // Changed in place: deleted first, one that then can't be added would be lost.
        var status = SecItemUpdate(query, new)
        if (status == errSecItemNotFound) {
            query.put(kSecValueData, data)
            CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
            status = SecItemAdd(query, null)
        }
        CFRelease(new)
        CFRelease(query)
        check(status == errSecSuccess) { "Keychain write failed: $status" }
    }

    override suspend fun delete(key: String) {
        val query = query(key)
        SecItemDelete(query)
        CFRelease(query)
    }

    private fun query(key: String): CFMutableDictionaryRef {
        val query = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)!!
        CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
        query.put(kSecAttrService, SERVICE)
        query.put(kSecAttrAccount, key)
        return query
    }

    /** Adds a Foundation object; the dictionary keeps its own reference. */
    private fun CFMutableDictionaryRef.put(key: platform.CoreFoundation.CFStringRef?, value: Any?) {
        val ref = CFBridgingRetain(value)
        CFDictionaryAddValue(this, key, ref)
        CFRelease(ref)
    }

    private companion object {
        const val SERVICE = "io.github.tiper.vigil"
    }
}
