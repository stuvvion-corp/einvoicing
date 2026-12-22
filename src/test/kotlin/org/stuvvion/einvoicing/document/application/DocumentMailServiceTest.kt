package org.stuvvion.einvoicing.document.application

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.document.application.port.output.*
import org.stuvvion.einvoicing.document.adapter.output.xml.BuyerEmailExtractorAdapter
import org.stuvvion.einvoicing.document.application.service.DocumentMailService
import org.stuvvion.einvoicing.document.domain.model.*
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

class DocumentMailServiceTest {
    private val org = UUID.randomUUID()
    private fun fa(email: String) = """<factura id="comprobante"><infoAdicional><campoAdicional nombre="Email">$email</campoAdicional><campoAdicional nombre="RUC Proveedor">1790000000001</campoAdicional></infoAdicional></factura>"""
    private fun auth(inner: String) = "<autorizacion><estado>AUTORIZADO</estado><comprobante><![CDATA[$inner]]></comprobante></autorizacion>"

    @Test fun `extrae el correo del comprobante directo y de la autorizacion con CDATA`() {
        assertEquals("a@b.com", BuyerEmailExtractorAdapter().extract(fa("a@b.com").toByteArray()))
        assertEquals("a@b.com", BuyerEmailExtractorAdapter().extract(auth(fa("a@b.com")).toByteArray()))
        assertEquals("ok@x.ec", BuyerEmailExtractorAdapter().extract(fa("malo, ok@x.ec; otro@y.com").toByteArray()))
    }

    @Test fun `rechaza correos invalidos, con saltos de linea o ausentes`() {
        assertNull(BuyerEmailExtractorAdapter().extract(fa("sin-arroba").toByteArray()))
        assertNull(BuyerEmailExtractorAdapter().extract(fa("a@b.com\nbcc:x@y.com").toByteArray()))
        assertNull(BuyerEmailExtractorAdapter().extract("<factura/>".toByteArray()))
        assertNull(BuyerEmailExtractorAdapter().extract("no es xml".toByteArray()))
    }

    @Test fun `un XML con DOCTYPE se rechaza (XXE)`() {
        assertNull(BuyerEmailExtractorAdapter().extract("""<!DOCTYPE f [<!ENTITY x SYSTEM "file:///etc/passwd">]><f>&x;</f>""".toByteArray()))
    }

    private fun doc(state: DocumentState): FiscalDocument {
        val base = "301020260117900123450011001001000000001123456781"
        return FiscalDocument(UUID.randomUUID(), org, UUID.randomUUID(), UUID.randomUUID(), DocumentType.FACTURA, SriEnvironment.TEST, 1,
            AccessKey.parse(base + AccessKey.checkDigit(base)), "1.1.0", state, TaxStatus.AUTHORIZED, "A1", Instant.now(),
            "05", "1710034065", "X", BigDecimal.TEN, 0, null, null, null, 3, Instant.now(), Instant.now())
    }
    class Sender(override val configured: Boolean) : DocumentMailSender {
        val sent = mutableListOf<Pair<String, List<String>>>(); var key = ""
        override suspend fun send(to: String, subject: String, html: String, text: String, attachments: List<MailAttachment>, idempotencyKey: String) {
            sent += to to attachments.map { it.filename }; key = idempotencyKey
        }
    }
    private fun svc(d: FiscalDocument, xml: ByteArray?, s: DocumentMailSender): DocumentMailService {
        val docs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(DocumentRepository::class.java)) { _, m, _ -> if (m.name == "findById") d else throw UnsupportedOperationException() } as DocumentRepository
        val arts = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ArtifactRepository::class.java)) { _, m, _ -> if (m.name == "latest") xml else throw UnsupportedOperationException() } as ArtifactRepository
        return DocumentMailService(docs, arts, object : RideRenderer { override fun renderHtml(xml: ByteArray) = "<html/>".toByteArray(); override fun renderPdf(xml: ByteArray) = "%PDF-".toByteArray() }, s, BuyerEmailExtractorAdapter())
    }

    @Test fun `envia XML y RIDE con clave de idempotencia estable`() = runBlocking {
        val d = doc(DocumentState.AUTHORIZED); val s = Sender(true)
        svc(d, auth(fa("c@d.com")).toByteArray(), s).mailAuthorized(org, d.id)
        assertEquals(1, s.sent.size); assertEquals("c@d.com", s.sent[0].first)
        assertEquals(listOf("${d.accessKey.value}.xml", "RIDE-${d.accessKey.value}.pdf"), s.sent[0].second)
        assertEquals("doc-${d.id}-authorized", s.key)
    }

    @Test fun `no envia si el correo no esta configurado, no hay email o no esta autorizado`() = runBlocking {
        val d = doc(DocumentState.AUTHORIZED)
        Sender(false).also { svc(d, fa("c@d.com").toByteArray(), it).mailAuthorized(org, d.id); assertTrue(it.sent.isEmpty()) }
        Sender(true).also { svc(d, "<factura/>".toByteArray(), it).mailAuthorized(org, d.id); assertTrue(it.sent.isEmpty()) }
        val n = doc(DocumentState.NOT_AUTHORIZED)
        Sender(true).also { svc(n, fa("c@d.com").toByteArray(), it).mailAuthorized(org, n.id); assertTrue(it.sent.isEmpty()) }
    }
}
