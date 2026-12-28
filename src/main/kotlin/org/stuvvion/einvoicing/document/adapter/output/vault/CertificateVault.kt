package org.stuvvion.einvoicing.document.adapter.output.vault

import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.sri.received.application.port.output.SriCredentialVault
import org.stuvvion.einvoicing.config.EinvoicingProperties
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Sellado AES-256-GCM del P12 y su contraseña.
 * Formato v2: version(1)=2 | keyId(1) | iv(12) | ciphertext+tag.  Formato v1 (heredado): version=1 | iv | ct, se abre con la clave kid=1.
 * El AAD liga el blob a (organización, emisor). Rotación de clave (ISO 27001 A.8.24): ver docs/18_ROTACION_SECRETOS.md —
 * se añade la clave nueva como `master-key` con `key-id` mayor, la anterior pasa a `previous-keys`, y `rekey-on-startup=true` re-sella todo.
 * Las claves vienen del entorno/gestor de secretos; NUNCA se escriben en logs.
 */
@Component
class CertificateVault(props: EinvoicingProperties) : SriCredentialVault {

    private val currentId = props.vault.keyId
    private val keys: Map<Int, SecretKeySpec>
    private val random = SecureRandom()

    init {
        require(currentId in 1..255) { "VAULT_KEY_ID debe estar entre 1 y 255" }
        val m = HashMap<Int, SecretKeySpec>()
        m[currentId] = parse(props.vault.masterKey, "VAULT_MASTER_KEY")
        props.vault.previousKeys.forEach { (k, v) ->
            val id = k.toIntOrNull()?.takeIf { it in 1..255 } ?: error("previous-keys: id inválido")
            require(id != currentId) { "previous-keys no puede repetir el key-id vigente" }
            m[id] = parse(v, "previous-keys[$k]")
        }
        keys = m
    }

    private fun parse(b64: String, name: String): SecretKeySpec {
        val raw = Base64.getDecoder().decode(b64)
        require(raw.size == 32) { "$name debe ser 32 bytes en base64" }
        return SecretKeySpec(raw, "AES")
    }

    override fun seal(plain: ByteArray, org: UUID, issuer: UUID): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, keys.getValue(currentId), GCMParameterSpec(128, iv))
        c.updateAAD(aad(org, issuer))
        return byteArrayOf(2, currentId.toByte()) + iv + c.doFinal(plain)
    }

    override fun open(sealed: ByteArray, org: UUID, issuer: UUID): ByteArray {
        require(sealed.size > 14) { "blob sellado inválido" }
        val (key, ivStart) = when (sealed[0].toInt()) {
            1 -> (keys[1] ?: throw IllegalStateException("falta la clave kid=1 para abrir un blob heredado")) to 1
            2 -> (keys[sealed[1].toInt() and 0xff] ?: throw IllegalStateException("falta la clave kid=${sealed[1].toInt() and 0xff}")) to 2
            else -> throw IllegalArgumentException("blob sellado inválido")
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.copyOfRange(ivStart, ivStart + 12)))
        c.updateAAD(aad(org, issuer))
        return c.doFinal(sealed, ivStart + 12, sealed.size - ivStart - 12)
    }

    /** ¿El blob ya usa la clave vigente y el formato actual? */
    fun isCurrent(sealed: ByteArray): Boolean = sealed.size > 2 && sealed[0].toInt() == 2 && (sealed[1].toInt() and 0xff) == currentId

    fun reseal(sealed: ByteArray, org: UUID, issuer: UUID): ByteArray = seal(open(sealed, org, issuer), org, issuer)

    private fun aad(org: UUID, issuer: UUID) = "$org|$issuer".toByteArray(Charsets.UTF_8)
}
