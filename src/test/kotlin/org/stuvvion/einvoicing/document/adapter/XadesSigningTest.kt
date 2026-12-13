package org.stuvvion.einvoicing.document.adapter

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.document.adapter.output.signing.XadesSigning
import org.stuvvion.einvoicing.document.adapter.output.xml.XsdValidatorAdapter
import org.stuvvion.einvoicing.document.domain.model.DocumentType
import org.stuvvion.einvoicing.testsupport.TestCertificates
import java.time.Duration
import java.time.Instant

class XadesSigningTest {
    private val golden = javaClass.getResourceAsStream("/golden/factura_1.1.0_minimo.xml")!!.readBytes()
    private val pw = TestCertificates.PASSWORD.toCharArray()

    @Test fun `firma XAdES-BES envuelta RSA-SHA1 y verifica criptograficamente`() {
        val signed = XadesSigning.sign(TestCertificates.signerP12, pw, golden)
        val x = signed.toString(Charsets.UTF_8)
        assertTrue(x.contains("http://www.w3.org/2000/09/xmldsig#rsa-sha1"), "algoritmo RSA-SHA1 exigido por el SRI")
        assertTrue(x.contains("http://www.w3.org/2000/09/xmldsig#enveloped-signature"), "firma envuelta")
        assertTrue(x.contains("URI=\"#comprobante\""), "referencia al comprobante")
        assertTrue(x.contains("xades:SigningCertificate>"), "SigningCertificate v1 (XAdES 1.3.2)")
        assertTrue(x.contains("<xades:MimeType>text/xml</xades:MimeType>"))
        assertTrue(x.contains("SignedProperties") && x.contains("SigningCertificate"), "propiedades XAdES-BES")
        val v = XadesSigning.verify(signed)
        assertTrue(v.valid, v.reason)
        assertTrue(v.signerSubject!!.contains("EMISOR DE PRUEBA"))
    }

    @Test fun `el comprobante firmado sigue validando contra el XSD oficial`() {
        val signed = XadesSigning.sign(TestCertificates.signerP12, pw, golden)
        assertEquals(emptyList<String>(), XsdValidatorAdapter().validate(signed, "1.1.0", DocumentType.FACTURA))
    }

    @Test fun `una alteracion posterior a la firma se detecta`() {
        val signed = XadesSigning.sign(TestCertificates.signerP12, pw, golden).toString(Charsets.UTF_8)
        val tampered = signed.replace("<importeTotal>115.00</importeTotal>", "<importeTotal>1.00</importeTotal>")
        assertNotEquals(signed, tampered, "el XML dorado debe contener el importe usado en la prueba")
        assertFalse(XadesSigning.verify(tampered.toByteArray()).valid)
    }

    @Test fun `xml sin firma no se considera valido`() {
        assertFalse(XadesSigning.verify(golden).valid)
    }

    @Test fun `certificado vencido no firma`() {
        val expired = TestCertificates.p12("CN=VENCIDO, C=EC", Instant.now().minus(Duration.ofDays(400)), Duration.ofDays(365))
        assertThrows(IllegalStateException::class.java) { XadesSigning.sign(expired, pw, golden) }
    }
}
