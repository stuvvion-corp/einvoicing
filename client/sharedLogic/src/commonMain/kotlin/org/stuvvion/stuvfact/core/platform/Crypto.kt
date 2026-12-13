package org.stuvvion.stuvfact.core.platform

/** Bytes aleatorios criptográficamente seguros (correlation id). */
expect fun secureRandomBytes(size: Int): ByteArray

/** SHA-256. suspend porque en Web usa crypto.subtle (asíncrono). */
expect suspend fun sha256(input: ByteArray): ByteArray
