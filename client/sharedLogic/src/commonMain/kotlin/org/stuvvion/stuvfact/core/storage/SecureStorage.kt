package org.stuvvion.stuvfact.core.storage

/**
 * Almacén de secretos por plataforma.
 * Android: Keystore (AES-GCM) · iOS: Keychain · Web: sessionStorage de la pestaña con caducidad por inactividad (WebSessionStorage).
 */
interface SecureStorage {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

/** Memoria volátil: pruebas. */
class InMemorySecureStorage : SecureStorage {
    private val data = HashMap<String, String>()
    override fun get(key: String): String? = data[key]
    override fun put(key: String, value: String) { data[key] = value }
    override fun remove(key: String) { data.remove(key) }
}
