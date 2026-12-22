package org.stuvvion.einvoicing.document.application.port.output

import java.time.Instant
import java.util.UUID

data class OutboxItem(val id: Long, val organizationId: UUID, val topic: String, val aggregateId: UUID, val attempts: Int)

interface OutboxRepository {
    suspend fun enqueue(org: UUID, topic: String, aggregateId: UUID, availableAt: Instant = Instant.now())
    suspend fun claim(limit: Int, now: Instant): List<OutboxItem>
    suspend fun markDone(id: Long)
    suspend fun markFailed(id: Long, error: String, retryAt: Instant)
}

object OutboxTopics { const val USAGE_REPORT = "usage.report"; const val WEBHOOK_DOCUMENT = "webhook.document" }

/** Notificación a sistemas del cliente (webhooks). Lanza si algún destino falla, para que la outbox reintente con backoff. */
interface WebhookNotifier { suspend fun notifyDocument(org: java.util.UUID, documentId: java.util.UUID) }
