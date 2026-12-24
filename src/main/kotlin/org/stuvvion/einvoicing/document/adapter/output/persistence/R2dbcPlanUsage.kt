package org.stuvvion.einvoicing.document.adapter.output.persistence

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.einvoicing.document.application.port.output.PlanUsagePort
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@Repository
class R2dbcPlanUsage(private val db: DatabaseClient) : PlanUsagePort {
    override suspend fun issuers(org: UUID): Long = count("SELECT count(*) c FROM einvoicing.issuer WHERE organization_id = :o AND active", org)

    override suspend fun emissionPoints(org: UUID): Long = count("SELECT count(*) c FROM einvoicing.emission_point WHERE organization_id = :o AND active", org)

    override suspend fun documentsSince(org: UUID, since: Instant): Long = count(
        "SELECT (SELECT count(*) FROM einvoicing.fiscal_document WHERE organization_id = :o AND environment = 2 AND created_at >= :s AND state NOT IN ('RETURNED','NOT_AUTHORIZED','FAILED')) " +
            "+ (SELECT count(*) FROM einvoicing.cl_document WHERE organization_id = :o AND environment = 2 AND created_at >= :s AND state NOT IN ('REJECTED','FAILED')) c",
        org, since,
    )

    private suspend fun count(sql: String, org: UUID, since: Instant? = null): Long {
        var spec = db.sql(sql).bind("o", org)
        if (since != null) spec = spec.bind("s", since.atOffset(ZoneOffset.UTC))
        return spec.map { r -> r.get("c", Number::class.java)!!.toLong() }.one().awaitSingle()
    }
}
