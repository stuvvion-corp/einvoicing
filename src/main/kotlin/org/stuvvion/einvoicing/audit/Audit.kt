package org.stuvvion.einvoicing.audit

import kotlinx.coroutines.reactor.awaitSingle
import org.slf4j.LoggerFactory
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.shared.Actor
import java.util.UUID

enum class Outcome { SUCCESS, DENIED, FAILURE }

interface AuditLog {
    /** Registra y nunca falla la operación de negocio: ante error de BD deja un log de nivel ERROR sin datos sensibles. */
    suspend fun record(actor: Actor, action: String, targetType: String?, targetId: String?, outcome: Outcome, detail: String? = null)
}

@Component
class R2dbcAuditLog(private val db: DatabaseClient) : AuditLog {
    private val log = LoggerFactory.getLogger(javaClass)
    override suspend fun record(actor: Actor, action: String, targetType: String?, targetId: String?, outcome: Outcome, detail: String?) {
        try {
            var s = db.sql("INSERT INTO einvoicing.audit_log (id, organization_id, actor_id, actor_role, action, target_type, target_id, outcome, correlation_id, detail) VALUES (:id,:o,:a,:r,:ac,:tt,:ti,:oc,:c,:d)")
                .bind("id", UUID.randomUUID()).bind("o", actor.organizationId).bind("a", actor.id.take(200)).bind("ac", action).bind("oc", outcome.name)
            s = if (actor.role == null) s.bindNull("r", String::class.java) else s.bind("r", actor.role.take(40))
            s = if (targetType == null) s.bindNull("tt", String::class.java) else s.bind("tt", targetType.take(40))
            s = if (targetId == null) s.bindNull("ti", String::class.java) else s.bind("ti", targetId.take(100))
            s = if (actor.correlationId == null) s.bindNull("c", String::class.java) else s.bind("c", actor.correlationId.take(64))
            s = if (detail == null) s.bindNull("d", String::class.java) else s.bind("d", detail.take(500))
            s.fetch().rowsUpdated().awaitSingle()
        } catch (e: Exception) {
            log.error("no se pudo registrar auditoría action={} outcome={}: {}", action, outcome, e.javaClass.simpleName)
        }
    }
}
