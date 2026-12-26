package org.stuvvion.einvoicing.certificate

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.shared.Actor
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class CertificateExpiryTest {
    private val now = Instant.parse("2026-12-13T12:00:00Z")
    private val t = listOf(30, 15, 7, 1)
    private fun days(d: Long) = now.plus(Duration.ofDays(d)).plusSeconds(60)

    @Test fun `politica de umbrales`() {
        assertNull(CertificateExpiryPolicy.thresholdFor(days(40), now, t, emptySet()))
        assertEquals(30, CertificateExpiryPolicy.thresholdFor(days(29), now, t, emptySet()))
        assertNull(CertificateExpiryPolicy.thresholdFor(days(20), now, t, setOf(30)))
        assertEquals(15, CertificateExpiryPolicy.thresholdFor(days(10), now, t, setOf(30)))
        assertEquals(7, CertificateExpiryPolicy.thresholdFor(days(3), now, t, emptySet()), "salta al aviso más cercano")
        assertEquals(0, CertificateExpiryPolicy.thresholdFor(now.minusSeconds(1), now, t, setOf(30, 15, 7, 1)))
        assertNull(CertificateExpiryPolicy.thresholdFor(now.minusSeconds(1), now, t, setOf(0)))
    }

    private class FakeRepo(val certs: List<ActiveCertificate>) : CertificateExpiryRepository {
        val alerted = mutableMapOf<UUID, MutableSet<Int>>()
        override suspend fun activeExpiringBefore(limit: Instant) = certs.filter { it.notAfter < limit }
        override suspend fun alertedThresholds(certificateId: UUID) = alerted[certificateId].orEmpty().toSet()
        override suspend fun markAlerted(cert: ActiveCertificate, thresholdDays: Int) = alerted.getOrPut(cert.id) { mutableSetOf() }.add(thresholdDays)
    }
    private class FakeAudit : AuditLog {
        val actions = mutableListOf<Pair<UUID, String>>()
        override suspend fun record(actor: Actor, action: String, targetType: String?, targetId: String?, outcome: Outcome, detail: String?) { actions += actor.organizationId to action }
    }

    @Test fun `el watcher avisa una sola vez por umbral y por tenant`() = runTest {
        val orgA = UUID.randomUUID(); val orgB = UUID.randomUUID()
        val repo = FakeRepo(listOf(
            ActiveCertificate(UUID.randomUUID(), orgA, UUID.randomUUID(), days(5)),
            ActiveCertificate(UUID.randomUUID(), orgB, UUID.randomUUID(), now.minusSeconds(10)),
            ActiveCertificate(UUID.randomUUID(), orgB, UUID.randomUUID(), days(200)),
        ))
        val audit = FakeAudit()
        val props = EinvoicingProperties(
            security = EinvoicingProperties.Security("aud", listOf("iss")),
            management = EinvoicingProperties.Management("http://m", "http://m/t", "c", "s", "stuvfact"),
            vault = EinvoicingProperties.Vault("x"), sri = EinvoicingProperties.Sri("a", "b", "c", "d"),
            signing = EinvoicingProperties.Signing(), outbox = EinvoicingProperties.Outbox(),
            provider = EinvoicingProperties.Provider("1790000000001", "X"),
        )
        val w = CertificateExpiryWatcher(repo, audit, props, Clock.fixed(now, ZoneOffset.UTC), SimpleMeterRegistry())
        assertEquals(2, w.check())
        assertEquals(0, w.check(), "no repite avisos")
        assertEquals(setOf(orgA to "CERTIFICATE_EXPIRING", orgB to "CERTIFICATE_EXPIRED"), audit.actions.toSet())
    }

    @Test fun `sin proveedor configurado falla explicitamente`() = runTest {
        val p = NoCertificateProvider()
        assertTrue(p.capabilities().isEmpty())
        assertThrows(ProviderNotAvailableException::class.java) {
            kotlinx.coroutines.runBlocking { p.find(UUID.randomUUID()) }
        }
    }
}
