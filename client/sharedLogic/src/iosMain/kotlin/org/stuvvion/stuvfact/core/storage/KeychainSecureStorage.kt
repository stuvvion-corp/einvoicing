package org.stuvvion.stuvfact.core.storage

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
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
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/** Keychain (kSecClassGenericPassword), accesible solo con el dispositivo desbloqueado y sin migrar a otros dispositivos. */
@OptIn(ExperimentalForeignApi::class)
class KeychainSecureStorage(private val service: String = "org.stuvvion.stuvfact") : SecureStorage {

    override fun get(key: String): String? = memScoped {
        val retained = mutableListOf<CFTypeRef?>()
        val query = dictionary(
            mapOf(
                kSecClass to kSecClassGenericPassword,
                kSecAttrService to retain(service, retained),
                kSecAttrAccount to retain(key, retained),
                kSecReturnData to kCFBooleanTrue,
                kSecMatchLimit to kSecMatchLimitOne,
            )
        )
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        retained.forEach { CFRelease(it) }
        if (status != errSecSuccess) return@memScoped null
        val data = CFBridgingRelease(result.value) as? NSData ?: return@memScoped null
        NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
    }

    override fun put(key: String, value: String) {
        remove(key)
        memScoped {
            val retained = mutableListOf<CFTypeRef?>()
            val data = NSString.create(string = value).dataUsingEncoding(NSUTF8StringEncoding)
            val query = dictionary(
                mapOf(
                    kSecClass to kSecClassGenericPassword,
                    kSecAttrService to retain(service, retained),
                    kSecAttrAccount to retain(key, retained),
                    kSecValueData to retain(data, retained),
                    kSecAttrAccessible to kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
                )
            )
            val status = SecItemAdd(query, null)
            CFRelease(query)
            retained.forEach { CFRelease(it) }
            check(status == errSecSuccess) { "Keychain SecItemAdd falló: $status" }
        }
    }

    override fun remove(key: String) {
        memScoped {
            val retained = mutableListOf<CFTypeRef?>()
            val query = dictionary(
                mapOf(
                    kSecClass to kSecClassGenericPassword,
                    kSecAttrService to retain(service, retained),
                    kSecAttrAccount to retain(key, retained),
                )
            )
            SecItemDelete(query)
            CFRelease(query)
            retained.forEach { CFRelease(it) }
        }
    }

    private fun retain(value: Any?, sink: MutableList<CFTypeRef?>): CFTypeRef? =
        CFBridgingRetain(value).also { sink.add(it) }

    private fun MemScope.dictionary(map: Map<CFStringRef?, CFTypeRef?>): CFDictionaryRef? {
        val keys = allocArrayOf(*map.keys.toTypedArray())
        val values = allocArrayOf(*map.values.toTypedArray())
        return CFDictionaryCreate(
            kCFAllocatorDefault,
            keys.reinterpret(),
            values.reinterpret(),
            map.size.convert(),
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )
    }
}
