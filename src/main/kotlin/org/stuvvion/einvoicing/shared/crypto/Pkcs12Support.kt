package org.stuvvion.einvoicing.shared.crypto

import org.stuvvion.einvoicing.shared.ValidationException
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.RSAKey
import java.time.Instant
import java.util.Collections

/** Entrada de firma seleccionada de un P12. El material privado vive solo en memoria durante la operación. */
class SigningEntry(val alias: String, val privateKey: PrivateKey, val chain: List<X509Certificate>) {
    val certificate: X509Certificate get() = chain.first()
}

data class CertificateMetadata(
    val subject: String, val serialHex: String, val notBefore: Instant, val notAfter: Instant,
    val keyAlgorithm: String, val fingerprintSha256: String,
)

/**
 * Lectura y validación de P12 con JDK puro. Lo comparten Ecuador (XAdES) y Chile (XMLDSig).
 * Criterio de selección (un P12 puede traer varias claves, p. ej. certificados vencidos): solo claves RSA ≥ 2048 bits,
 * certificado vigente y uso de firma digital; entre ellas la de mayor vencimiento.
 */
object Pkcs12Support {
    const val MAX_BYTES = 200 * 1024

    fun load(p12: ByteArray, password: CharArray): KeyStore {
        require(p12.size <= MAX_BYTES) { "P12 demasiado grande" }
        return try {
            KeyStore.getInstance("PKCS12").also { it.load(ByteArrayInputStream(p12), password) }
        } catch (e: Exception) {
            // Mensaje genérico: no distinguir contraseña errónea de archivo corrupto ni filtrar detalles del archivo.
            throw ValidationException(listOf("no se pudo abrir el P12: archivo inválido o contraseña incorrecta"))
        }
    }

    fun select(ks: KeyStore, password: CharArray, now: Instant): SigningEntry {
        val candidates = Collections.list(ks.aliases()).filter { ks.isKeyEntry(it) }.mapNotNull { alias ->
            val key = runCatching { ks.getKey(alias, password) as? PrivateKey }.getOrNull() ?: return@mapNotNull null
            val chain = ks.getCertificateChain(alias)?.filterIsInstance<X509Certificate>() ?: return@mapNotNull null
            if (chain.isEmpty()) return@mapNotNull null
            SigningEntry(alias, key, chain)
        }.filter { e ->
            val c = e.certificate
            val ku = c.keyUsage
            val kuOk = ku == null || ku[0] || ku[1] // digitalSignature o nonRepudiation
            val rsaOk = (e.privateKey as? RSAKey)?.modulus?.bitLength()?.let { it >= 2048 } == true
            val valid = !now.isBefore(c.notBefore.toInstant()) && now.isBefore(c.notAfter.toInstant())
            kuOk && rsaOk && valid
        }
        return candidates.maxByOrNull { it.certificate.notAfter } ?: throw ValidationException(
            listOf("el P12 no contiene un certificado RSA >= 2048 bits, vigente y de firma digital"),
        )
    }

    /** Prueba que la clave privada corresponde a la pública del certificado (firma y verifica un reto). */
    fun selfTest(e: SigningEntry) {
        val s = Signature.getInstance("SHA256withRSA").apply { initSign(e.privateKey); update(CHALLENGE) }
        val sig = s.sign()
        val ok = Signature.getInstance("SHA256withRSA").apply { initVerify(e.certificate.publicKey); update(CHALLENGE) }.verify(sig)
        if (!ok) throw ValidationException(listOf("la clave privada no corresponde al certificado del P12"))
    }

    fun metadata(e: SigningEntry): CertificateMetadata {
        val c = e.certificate
        val fp = MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString("") { "%02x".format(it) }
        return CertificateMetadata(c.subjectX500Principal.name, c.serialNumber.toString(16), c.notBefore.toInstant(), c.notAfter.toInstant(), e.privateKey.algorithm, fp)
    }

    private val CHALLENGE = "stuvvion-selftest".toByteArray()
}
