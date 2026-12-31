package org.stuvvion.einvoicing.received.adapter.security

import org.stuvvion.einvoicing.received.port.VaultCipherPort
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Component
class AesGcmVaultCipherAdapter(
    @Value("\${einvoicing.vault.master-key}") private val masterKeyBase64: String
) : VaultCipherPort {

    private val secureRandom = SecureRandom()
    private val keySpec: SecretKeySpec by lazy {
        val rawKey = Base64.getDecoder().decode(masterKeyBase64.trim())
        require(rawKey.size == 32) { "VAULT_MASTER_KEY debe ser una clave AES-256 de 32 bytes codificada en Base64" }
        SecretKeySpec(rawKey, "AES")
    }

    override fun encrypt(plainText: String): String {
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))

        val payload = ByteBuffer.allocate(iv.size + encrypted.size)
            .put(iv)
            .put(encrypted)
            .array()

        return Base64.getEncoder().encodeToString(payload)
    }

    override fun decrypt(cipherTextBase64: String): String {
        val decoded = Base64.getDecoder().decode(cipherTextBase64)
        val buffer = ByteBuffer.wrap(decoded)
        val iv = ByteArray(12).also { buffer.get(it) }
        val cipherBytes = ByteArray(buffer.remaining()).also { buffer.get(it) }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
        val plainBytes = cipher.doFinal(cipherBytes)

        return String(plainBytes, StandardCharsets.UTF_8)
    }
}
