package org.stuvvion.stuvfact.core.platform

import kotlin.js.Promise
import kotlinx.coroutines.await

actual fun secureRandomBytes(size: Int): ByteArray {
    val array = js("new Int8Array(size)")
    js("crypto.getRandomValues(array)")
    return array.unsafeCast<ByteArray>()
}

actual suspend fun sha256(input: ByteArray): ByteArray {
    val data = input.unsafeCast<Any>() // ByteArray es Int8Array en Kotlin/JS
    val buffer = js("crypto.subtle.digest('SHA-256', data)").unsafeCast<Promise<dynamic>>().await()
    return js("new Int8Array(buffer)").unsafeCast<ByteArray>()
}
