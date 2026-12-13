package org.stuvvion.einvoicing.testsupport

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.time.Duration
import java.time.Instant
import java.util.Date

/**
 * P12 autofirmado generado en memoria para pruebas: ningún material criptográfico se versiona (*.p12 está en .gitignore).
 * Equivale al antiguo `certs/test-signer.p12` (alias `signer`, contraseña `changeit`, vigencia 10 años).
 */
object TestCertificates {
    const val PASSWORD = "changeit"

    /** Copia nueva en cada acceso: el código de producción pone a cero los buffers tras usarlos. */
    val signerP12: ByteArray get() = cached.copyOf()
    private val cached: ByteArray by lazy { p12("CN=EMISOR DE PRUEBA S.A., O=STUVVION TEST, C=EC", Instant.now().minus(Duration.ofDays(1)), Duration.ofDays(3650)) }

    fun p12(subject: String, notBefore: Instant, validity: Duration, password: String = PASSWORD): ByteArray {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name(subject)
        val holder = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(System.nanoTime()), Date.from(notBefore), Date.from(notBefore.plus(validity)), name, kp.public)
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.nonRepudiation))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(kp.private))
        val cert = JcaX509CertificateConverter().getCertificate(holder)
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        ks.setKeyEntry("signer", kp.private, password.toCharArray(), arrayOf(cert))
        return ByteArrayOutputStream().also { ks.store(it, password.toCharArray()) }.toByteArray()
    }
}
