package org.stuvvion.einvoicing.sri.received.application

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

data class SriDownloadJob(val id: UUID, val organizationId: UUID, val issuerId: UUID, val accessKey: String, val attempts: Int)
data class SriPendingDownload(
    val accessKey: String, val status: String, val attempts: Int,
    val nextAttemptAt: OffsetDateTime, val lastError: String?,
)

@Repository
class SriDownloadRepository(private val db: DatabaseClient) {

    suspend fun ownsIssuer(org: UUID, issuerId: UUID): Boolean =
        db.sql("SELECT 1 FROM einvoicing.issuer WHERE organization_id=:o AND id=:i")
            .bind("o", org).bind("i", issuerId).map { _ -> true }.one().awaitSingleOrNull() == true

    suspend fun isImported(org: UUID, accessKey: String): Boolean =
        db.sql("SELECT 1 FROM einvoicing.received_document WHERE organization_id=:o AND access_key=:k")
            .bind("o", org).bind("k", accessKey).map { _ -> true }.one().awaitSingleOrNull() == true

    /** Idempotente. Un FAILED vuelve a la cola; un PENDING se adelanta. */
    suspend fun enqueue(org: UUID, issuerId: UUID, accessKey: String, error: String? = null) {
        var spec = db.sql(
            "INSERT INTO einvoicing.sri_download (id,organization_id,issuer_id,access_key,next_attempt_at,last_error) " +
                "VALUES (:id,:o,:i,:k,now() + interval '1 minute',:e) " +
                "ON CONFLICT (organization_id,access_key) DO UPDATE SET issuer_id=excluded.issuer_id,status='PENDING'," +
                "attempts=0,next_attempt_at=excluded.next_attempt_at,last_error=excluded.last_error,updated_at=now() " +
                "WHERE einvoicing.sri_download.status <> 'DOWNLOADING'"
        ).bind("id", UUID.randomUUID()).bind("o", org).bind("i", issuerId).bind("k", accessKey)
        spec = if (error == null) spec.bindNull("e", String::class.java) else spec.bind("e", error.take(500))
        spec.fetch().rowsUpdated().awaitSingle()
    }

    /** next_attempt_at actúa como lease: si el proceso muere, el trabajo se vuelve a tomar. */
    suspend fun claimNext(): SriDownloadJob? =
        db.sql(
            "UPDATE einvoicing.sri_download SET status='DOWNLOADING',attempts=attempts+1," +
                "next_attempt_at=now() + interval '10 minutes',updated_at=now() " +
                "WHERE id=(SELECT id FROM einvoicing.sri_download WHERE status IN ('PENDING','DOWNLOADING') " +
                "AND next_attempt_at <= now() ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED) " +
                "RETURNING id,organization_id,issuer_id,access_key,attempts"
        ).map { r ->
            SriDownloadJob(
                r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!,
                r.get("issuer_id", UUID::class.java)!!, r.get("access_key", String::class.java)!!.trim(),
                r.get("attempts", Number::class.java)!!.toInt(),
            )
        }.one().awaitSingleOrNull()

    suspend fun finish(id: UUID, status: String, error: String? = null) {
        var spec = db.sql("UPDATE einvoicing.sri_download SET status=:s,last_error=:e,updated_at=now() WHERE id=:id")
            .bind("s", status).bind("id", id)
        spec = if (error == null) spec.bindNull("e", String::class.java) else spec.bind("e", error.take(500))
        spec.fetch().rowsUpdated().awaitSingle()
    }

    suspend fun retry(id: UUID, delay: Duration, error: String) {
        db.sql(
            "UPDATE einvoicing.sri_download SET status='PENDING',last_error=:e,updated_at=now()," +
                "next_attempt_at=now() + make_interval(secs => :s) WHERE id=:id"
        ).bind("e", error.take(500)).bind("s", delay.seconds.toDouble()).bind("id", id)
            .fetch().rowsUpdated().awaitSingle()
    }

    suspend fun open(org: UUID, issuerId: UUID): List<SriPendingDownload> =
        db.sql(
            "SELECT access_key,status,attempts,next_attempt_at,last_error FROM einvoicing.sri_download " +
                "WHERE organization_id=:o AND issuer_id=:i AND status <> 'DONE' ORDER BY created_at LIMIT 500"
        ).bind("o", org).bind("i", issuerId).map { r ->
            SriPendingDownload(
                r.get("access_key", String::class.java)!!.trim(), r.get("status", String::class.java)!!,
                r.get("attempts", Number::class.java)!!.toInt(),
                r.get("next_attempt_at", OffsetDateTime::class.java)!!, r.get("last_error", String::class.java),
            )
        }.all().asFlow().toList()

    suspend fun portalContext(org: UUID, issuerId: UUID): String? =
        db.sql(
            "SELECT ruc FROM einvoicing.issuer i WHERE organization_id=:o AND id=:i AND NOT EXISTS (" +
                "SELECT 1 FROM einvoicing.sri_received_sync s WHERE s.organization_id=:o AND s.issuer_id=:i " +
                "AND s.status IN ('AUTHENTICATING','EXTRACTING','DOWNLOADING','PROCESSING'))"
        ).bind("o", org).bind("i", issuerId).map { r -> r.get("ruc", String::class.java)!!.trim() }.one().awaitSingleOrNull()
}
