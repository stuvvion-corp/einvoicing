package org.stuvvion.einvoicing.certificate

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcCertificateExpiryRepository(private val db: DatabaseClient) : CertificateExpiryRepository {

    // Proceso de sistema transversal a tenants: solo lee metadatos (nunca sealed_p12 / sealed_password).
    override suspend fun activeExpiringBefore(limit: Instant): List<ActiveCertificate> =
        db.sql("SELECT id, organization_id, issuer_id, not_after FROM einvoicing.certificate WHERE active AND not_after < :l ORDER BY not_after LIMIT 1000")
            .bind("l", limit.atOffset(ZoneOffset.UTC))
            .map { r -> ActiveCertificate(r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!,
                r.get("issuer_id", UUID::class.java)!!, r.get("not_after", OffsetDateTime::class.java)!!.toInstant()) }
            .all().asFlow().toList()

    override suspend fun alertedThresholds(certificateId: UUID): Set<Int> =
        db.sql("SELECT threshold_days FROM einvoicing.certificate_expiry_alert WHERE certificate_id = :c").bind("c", certificateId)
            .map { r -> r.get("threshold_days", Integer::class.java)!!.toInt() }.all().asFlow().toList().toSet()

    override suspend fun markAlerted(cert: ActiveCertificate, thresholdDays: Int): Boolean =
        db.sql("INSERT INTO einvoicing.certificate_expiry_alert (certificate_id, organization_id, threshold_days) VALUES (:c,:o,:t) ON CONFLICT DO NOTHING")
            .bind("c", cert.id).bind("o", cert.organizationId).bind("t", thresholdDays)
            .fetch().rowsUpdated().awaitSingle() > 0
}
