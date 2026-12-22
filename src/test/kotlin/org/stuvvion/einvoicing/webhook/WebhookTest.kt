package org.stuvvion.einvoicing.webhook

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.adapter.output.vault.CertificateVault
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.shared.Actor
import org.stuvvion.einvoicing.shared.ForbiddenException
import org.stuvvion.einvoicing.shared.ValidationException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.net.InetAddress
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

class WebhookTest {
    private val org = UUID.randomUUID()
    private val owner = Actor(org, "u", "OWNER", null)
    private val member = Actor(org, "u2", "MEMBER", null)
    private val clock = Clock.fixed(Instant.parse("2026-12-22T10:00:00Z"), ZoneOffset.UTC)

    private val vault = CertificateVault(EinvoicingProperties(
        security = EinvoicingProperties.Security("aud", listOf("iss")),
        management = EinvoicingProperties.Management("http://m", "http://m/t", "c", "s", "stuvfact"),
        vault = EinvoicingProperties.Vault(Base64.getEncoder().encodeToString(ByteArray(32) { 7 }), 1, emptyMap()),
        sri = EinvoicingProperties.Sri("a", "b", "c", "d"), signing = EinvoicingProperties.Signing(), outbox = EinvoicingProperties.Outbox(),
        provider = EinvoicingProperties.Provider("1790000000001", "X"),
    ))

    private val deliveries = mutableListOf<WebhookDelivery>()

    private class MemRepo : WebhookEndpointRepository {
        val rows = mutableListOf<WebhookEndpoint>()
        override suspend fun insert(e: WebhookEndpoint) { rows += e }
        override suspend fun list(org: UUID) = rows.filter { it.organizationId == org && it.active }
        override suspend fun delete(org: UUID, id: UUID) = rows.removeIf { it.organizationId == org && it.id == id }
    }
    private val audit = object : AuditLog { override suspend fun record(actor: Actor, action: String, targetType: String?, targetId: String?, outcome: Outcome, detail: String?) {} }

    private fun doc(): FiscalDocument {
        val base = "301020260117900123450011001001000000001123456781"
        return FiscalDocument(UUID.randomUUID(), org, UUID.randomUUID(), UUID.randomUUID(), DocumentType.FACTURA, SriEnvironment.TEST, 1,
            AccessKey.parse(base + AccessKey.checkDigit(base)), "1.1.0", DocumentState.AUTHORIZED, TaxStatus.AUTHORIZED, "A1", Instant.parse("2026-12-22T09:00:00Z"),
            "05", "1710034065", "X", BigDecimal.TEN, 0, null, null, null, 3, Instant.now(), Instant.now())
    }
    private fun docs(d: FiscalDocument) = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(DocumentRepository::class.java)) { _, m, _ ->
        // suspend fun findById(org, id, continuation) -> devuelve el documento directamente (sin suspender)
        if (m.name == "findById") d else throw UnsupportedOperationException(m.name)
    } as DocumentRepository

    private fun svc(repo: WebhookEndpointRepository, d: FiscalDocument, sender: WebhookSender) = WebhookService(repo, docs(d), vault, sender, clock, audit) { deliveries += it }

    @Test fun `la firma es HMAC-SHA256 determinista sobre t y cuerpo`() {
        val s = WebhookSigner.sign("k".toByteArray(), 1700000000, "{}".toByteArray())
        assertTrue(s.startsWith("t=1700000000,v1=") && s.length == "t=1700000000,v1=".length + 64)
        assertEquals(s, WebhookSigner.sign("k".toByteArray(), 1700000000, "{}".toByteArray()))
        assertNotEquals(s, WebhookSigner.sign("k2".toByteArray(), 1700000000, "{}".toByteArray()))
        assertNotEquals(s, WebhookSigner.sign("k".toByteArray(), 1700000001, "{}".toByteArray()))
    }

    @Test fun `la politica de URL rechaza http, credenciales, puerto, localhost e IPs internas`() {
        listOf("http://a.com/x", "https://u:p@a.com/x", "https://a.com:8443/x", "https://localhost/x", "https://svc.internal/x", "ftp://a.com", "no es url")
            .forEach { assertThrows(ValidationException::class.java, { WebhookUrlPolicy.validateSyntax(it) }, it) }
        assertNotNull(WebhookUrlPolicy.validateSyntax("https://hooks.ejemplo.com/stuvfact"))
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "224.0.0.1")
            .forEach { assertTrue(WebhookUrlPolicy.isForbidden(InetAddress.getByName(it)), it) }
        assertFalse(WebhookUrlPolicy.isForbidden(InetAddress.getByName("8.8.8.8")))
    }

    @Test fun `solo el OWNER administra webhooks`() = runBlocking {
        val s = svc(MemRepo(), doc()) { _, _, _, _ -> 200 }
        assertThrows(ForbiddenException::class.java) { runBlocking { s.create(member, "https://hooks.ejemplo.com/a") } }
        Unit
    }

    @Test fun `entrega firmada al endpoint con el secreto devuelto al crear`() = runBlocking {
        val repo = MemRepo(); val d = doc(); val calls = mutableListOf<Triple<String, String, String>>()
        val s = svc(repo, d) { url, body, sig, id -> calls += Triple(url, sig, String(body)); 200 }
        // Evita DNS real: inserta el endpoint directamente con un secreto sellado conocido.
        val eid = UUID.randomUUID()
        repo.insert(WebhookEndpoint(eid, org, "https://93.184.216.34/h", vault.seal("whsec_x".toByteArray(), org, eid), true))
        s.notifyDocument(org, d.id)
        assertEquals(1, calls.size)
        val (_, sig, body) = calls[0]
        assertEquals(WebhookSigner.sign("whsec_x".toByteArray(), clock.instant().epochSecond, body.toByteArray()), sig)
        assertTrue(body.contains("\"type\":\"document.authorized\"") && body.contains("\"authorizationNumber\":\"A1\""))
        assertTrue(body.contains("evt_${d.id}_3"))
        assertFalse(body.contains("whsec_"))
    }

    @Test fun `un destino que falla provoca reintento de la outbox`() = runBlocking {
        val repo = MemRepo(); val d = doc()
        val s = svc(repo, d) { _, _, _, _ -> 500 }
        val eid = UUID.randomUUID()
        repo.insert(WebhookEndpoint(eid, org, "https://93.184.216.34/h", vault.seal("whsec_x".toByteArray(), org, eid), true))
        assertThrows(IllegalStateException::class.java) { runBlocking { s.notifyDocument(org, d.id) } }
        assertEquals(listOf<Int?>(500), deliveries.map { it.status })
    }

    @Test fun `un endpoint a IP privada no recibe nada aunque este registrado`() = runBlocking {
        val repo = MemRepo(); val d = doc(); var hits = 0
        val s = svc(repo, d) { _, _, _, _ -> hits++; 200 }
        val eid = UUID.randomUUID()
        repo.insert(WebhookEndpoint(eid, org, "https://10.0.0.5/h", vault.seal("whsec_x".toByteArray(), org, eid), true))
        assertThrows(IllegalStateException::class.java) { runBlocking { s.notifyDocument(org, d.id) } }
        assertEquals(0, hits)
        assertNull(deliveries.single().status)
        assertEquals("ValidationException", deliveries.single().error)
    }
}
