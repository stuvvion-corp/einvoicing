package org.stuvvion.einvoicing.contingency

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcContingencyRepository(private val db: DatabaseClient) : ContingencyRepository {

    private val pending = "state IN ('SIGNED','SUBMITTING','SUBMISSION_UNCERTAIN','SUBMITTED','PROCESSING')"

    override suspend fun stats(org: UUID): QueueStats {
        val rows = db.sql("SELECT state, count(*) c, min(created_at) o FROM einvoicing.fiscal_document WHERE organization_id = :o AND $pending GROUP BY state")
            .bind("o", org)
            .map { r -> Triple(r.get("state", String::class.java)!!, r.get("c", Number::class.java)!!.toLong(), r.get("o", OffsetDateTime::class.java)?.toInstant()) }
            .all().asFlow().toList()
        return QueueStats(rows.sumOf { it.second }, rows.mapNotNull { it.third }.minOrNull(), rows.associate { it.first to it.second })
    }

    override suspend fun globalOldestPending(): Instant? =
        db.sql("SELECT min(created_at) o FROM einvoicing.fiscal_document WHERE $pending")
            .map { r -> r.get("o", OffsetDateTime::class.java)?.toInstant() }.one().awaitSingleOrNull()

    override suspend fun pullForward(now: Instant): Int =
        db.sql("UPDATE einvoicing.fiscal_document SET next_attempt_at = :n WHERE $pending AND (next_attempt_at IS NULL OR next_attempt_at > :n)")
            .bind("n", now.atOffset(ZoneOffset.UTC)).fetch().rowsUpdated().awaitSingle().toInt()
}

@Repository
class R2dbcContingencyRepository(private val db: DatabaseClient) : ContingencyRepository {

    private val pending = "state IN ('SIGNED','SUBMITTING','SUBMISSION_UNCERTAIN','SUBMITTED','PROCESSING')"

    override suspend fun stats(org: UUID): QueueStats {
        val rows = db.sql("SELECT state, count(*) c, min(created_at) o FROM einvoicing.fiscal_document WHERE organization_id = :o AND $pending GROUP BY state")
            .bind("o", org)
            .map { r -> Triple(r.get("state", String::class.java)!!, r.get("c", Number::class.java)!!.toLong(), r.get("o", OffsetDateTime::class.java)?.toInstant()) }
            .all().asFlow().toList()
        return QueueStats(rows.sumOf { it.second }, rows.mapNotNull { it.third }.minOrNull(), rows.associate { it.first to it.second })
    }

    // Cola global: Ecuador (fiscal_document) + Chile (cl_document). Misma lista de estados no terminales.
    override suspend fun globalOldestPending(): Instant? =
        db.sql("SELECT min(o) o FROM (SELECT min(created_at) o FROM einvoicing.fiscal_document WHERE $pending UNION ALL SELECT min(created_at) FROM einvoicing.cl_document WHERE $pending) u")
            .map { r -> r.get("o", OffsetDateTime::class.java)?.toInstant() }.one().awaitSingleOrNull()

    override suspend fun globalPendingCount(): Long =
        db.sql("SELECT (SELECT count(*) FROM einvoicing.fiscal_document WHERE $pending) + (SELECT count(*) FROM einvoicing.cl_document WHERE $pending) c")
            .map { r -> r.get("c", Number::class.java)!!.toLong() }.one().awaitSingle()

    override suspend fun pullForward(now: Instant): Int =
        db.sql("UPDATE einvoicing.fiscal_document SET next_attempt_at = :n WHERE $pending AND (next_attempt_at IS NULL OR next_attempt_at > :n)")
            .bind("n", now.atOffset(ZoneOffset.UTC)).fetch().rowsUpdated().awaitSingle().toInt()
}