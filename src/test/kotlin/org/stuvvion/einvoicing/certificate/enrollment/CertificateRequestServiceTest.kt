package org.stuvvion.einvoicing.certificate.enrollment

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.certificate.*
import org.stuvvion.einvoicing.certificate.enrollment.application.*
import org.stuvvion.einvoicing.certificate.enrollment.application.CertificateRequestStatus.*
import org.stuvvion.einvoicing.document.application.port.output.IssuerRepository
import org.stuvvion.einvoicing.document.domain.model.SriEnvironment
import org.stuvvion.einvoicing.issuer.domain.model.Issuer
import org.stuvvion.einvoicing.shared.*
import java.math.BigDecimal
import java.time.*
import java.util.UUID

class CertificateRequestServiceTest {
    private val org = UUID.randomUUID(); private val issuerId = UUID.randomUUID(); private val ref = UUID.randomUUID()
    private var now = Instant.parse("2026-12-26T12:00:00Z")
    private val clock = object : Clock() { override fun instant() = now; override fun getZone(): ZoneId = ZoneOffset.UTC; override fun withZone(z: ZoneId) = this }

    private inner class FakeProvider : CertificateProviderPort {
        var submissions = 0; var onSubmit: () -> UUID = { ref }; var records = listOf<ProviderRecord>()
        override val providerId = "fake"
        override fun capabilities() = ProviderCapability.entries.toSet()
        override suspend fun products() = listOf(CertificateProduct(Fixtures.PRODUCT, "A", "Archivo"))
        override suspend fun submit(application: CertificateApplication, companyRuc: String?): UUID { submissions++; return onSubmit() }
        override suspend fun find(reference: UUID) = records.firstOrNull { it.reference == reference }
        override suspend fun findByHolder(identification: String) = records
        override suspend fun balance(): BigDecimal = BigDecimal.TEN
    }
    private class FakeRepo : CertificateRequestRepository {
        val rows = linkedMapOf<UUID, CertificateRequest>(); val linked = mutableSetOf<UUID>()
        override suspend fun findByKey(org: UUID, key: String) = rows.values.firstOrNull { it.organizationId == org && it.idempotencyKey == key }
        override suspend fun insert(r: CertificateRequest): Boolean {
            if (rows.values.any { it.issuerId == r.issuerId && it.status.open }) return false
            rows[r.id] = r; return true
        }
        override suspend fun list(org: UUID, issuerId: UUID) = rows.values.toList()
        override suspend fun update(r: CertificateRequest, from: CertificateRequestStatus) = (rows[r.id]?.status == from).also { if (it) rows[r.id] = r }
        override suspend fun isLinked(reference: UUID) = reference in linked
        override suspend fun claimDue(now: Instant, checkedBefore: Instant, staleBefore: Instant, limit: Int) =
            rows.values.filter { it.status.open && (it.status != SUBMITTING || it.createdAt < staleBefore) }
    }
    private val issuers = object : IssuerRepository {
        override suspend fun findIssuer(org: UUID, id: UUID) = if (org == this@CertificateRequestServiceTest.org && id == issuerId)
            Issuer(id, org, "1710034065001", "X", null, "QUITO", false, null, null, null, SriEnvironment.TEST, true) else null
        override suspend fun findEmissionPoint(org: UUID, id: UUID) = null
        override suspend fun activeCertificate(org: UUID, issuerId: UUID) = null
    }
    private val audit = object : AuditLog {
        override suspend fun record(actor: Actor, action: String, targetType: String?, targetId: String?, outcome: Outcome, detail: String?) {}
    }
    private val provider = FakeProvider(); private val repo = FakeRepo()
    private fun service(p: CertificateProviderPort = provider, allowed: List<UUID> = listOf(org)) =
        CertificateRequestService(p, repo, issuers, audit, Fixtures.props("https://x.ec", allowed = allowed), clock)
    private val service = service()
    private val ctx = RequestContext(org, "u", null)
    private fun submit(key: String = "k1", app: CertificateApplication = Fixtures.application(), s: CertificateRequestService = service) = runBlocking { s.submit(ctx, issuerId, key, app) }
    private fun poll() = runBlocking { service.poll() }
    private fun record(status: String = "NEW", at: Instant = now, id: UUID = ref) = ProviderRecord(id, "1710034065", Fixtures.PRODUCT, at, status)

    @Test fun `repetir la clave no compra dos veces y otra solicitud abierta se rechaza`() {
        val first = submit()
        assertEquals(IN_REVIEW, first.status); assertEquals(ref, first.providerReference)
        assertEquals(first, submit())
        assertThrows<ConflictException> { submit(app = Fixtures.application(Fixtures.data.copy(city = "Loja"))) }
        assertThrows<ConflictException> { submit("k2") }
        assertEquals(1, provider.submissions)
    }

    @Test fun `solo organizaciones habilitadas y con proveedor`() {
        assertThrows<ForbiddenException> { submit(s = service(allowed = emptyList())) }
        assertThrows<ForbiddenException> { submit(s = service(NoCertificateProvider())) }
        assertThrows<NotFoundException> { runBlocking { service.submit(ctx, UUID.randomUUID(), "k", Fixtures.application()) } }
        assertEquals(0, provider.submissions)
    }

    @Test fun `rechazo libera al emisor para corregir`() {
        provider.onSubmit = { throw ProviderRejectedException("office es requerido") }
        assertThrows<ValidationException> { submit() }
        assertEquals(FAILED, repo.rows.values.single().status)
        provider.onSubmit = { ref }
        assertEquals(IN_REVIEW, submit("k2").status)
    }

    @Test fun `envio incierto se concilia sin reenviar`() {
        provider.onSubmit = { throw ProviderUncertainException("timeout") }
        assertEquals(UNCERTAIN, submit().status)
        assertEquals(UNCERTAIN, submit().status, "repetir la clave no reenvía")
        provider.records = listOf(record(at = now.minus(Duration.ofDays(30)), id = UUID.randomUUID()))
        assertEquals(0, poll(), "ignora solicitudes antiguas de la misma persona")
        provider.records += record("IN_VALIDATION")
        assertEquals(1, poll())
        assertEquals(ref, repo.rows.values.single().providerReference)
        assertEquals(1, provider.submissions)
    }

    @Test fun `incierta ambigua o ya vinculada no se asigna, y sin registro se da por fallida a las 2 horas`() {
        provider.onSubmit = { throw ProviderUncertainException("timeout") }
        submit()
        provider.records = listOf(record(), record(id = UUID.randomUUID()))
        assertEquals(0, poll())
        provider.records = listOf(record()); repo.linked += ref
        assertEquals(0, poll())
        now = now.plus(Duration.ofMinutes(121))
        assertEquals(1, poll())
        assertEquals(FAILED, repo.rows.values.single().status)
    }

    @Test fun `seguimiento por estados documentados`() {
        submit()
        for ((raw, expected) in listOf("NEW" to IN_REVIEW, "UPDATE_REQUESTED" to ACTION_REQUIRED, "UPDATED" to IN_REVIEW, "APPROVED" to IN_REVIEW, "ISSUED" to ISSUED)) {
            provider.records = listOf(record(raw)); poll()
            assertEquals(expected, repo.rows.values.single().status, raw)
        }
        assertEquals(0, poll(), "ISSUED es final")
    }

    @Test fun `validaciones`() {
        val today = LocalDate.of(2026, 12, 26)
        fun v(d: ApplicantData = Fixtures.data, files: List<Attachment> = Fixtures.photos, ruc: String = "1710034065001") = CertificateApplication(d, files).violations(ruc, today)
        assertEquals(emptyList<String>(), v())
        fun assertHas(field: String, l: List<String>) = assertTrue(l.any { it.startsWith(field) }, "$field en $l")
        assertHas("dataConsent", v(Fixtures.data.copy(dataConsent = false)))
        assertHas("phone", v(Fixtures.data.copy(phone = "593984123456")))
        assertHas("fingerprintCode", v(Fixtures.data.copy(fingerprintCode = null)))
        assertHas("seniorVideo", v(Fixtures.data.copy(birthDate = LocalDate.of(1955, 1, 1))))
        assertHas("identification", v(ruc = "1790012345001"))
        assertHas("rucFile", v(Fixtures.data.copy(company = CompanyData("A", "B", "C")), ruc = "1790012345001"))
        assertHas("selfie", v(files = Fixtures.photos.dropLast(1)))
        assertHas("selfie", v(files = Fixtures.photos.dropLast(1) + Attachment(AttachmentKind.SELFIE, "%PDF-1.7".toByteArray())))
    }
}
