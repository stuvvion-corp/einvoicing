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

object OutboxTopics { const val USAGE_REPORT = "usage.report"; const val WEBHOOK_DOCUMENT = "webhook.document"; const val EMAIL_DOCUMENT = "email.document" }

/** Notificación a sistemas del cliente (webhooks). Lanza si algún destino falla, para que la outbox reintente con backoff. */
interface WebhookNotifier { suspend fun notifyDocument(org: java.util.UUID, documentId: java.util.UUID) }

/** Envío del comprobante autorizado al comprador. No hace nada si no hay correo o el correo no está configurado; lanza ante fallo transitorio. */
interface DocumentMailer {
    suspend fun mailAuthorized(org: java.util.UUID, documentId: java.util.UUID)
    /** Envío pedido por una persona; [to] sustituye al correo del comprobante. */
    suspend fun resend(org: java.util.UUID, documentId: java.util.UUID, to: String? = null)
}

class MailAttachment(val filename: String, val content: ByteArray)
interface DocumentMailSender {
    val configured: Boolean
    /** @param idempotencyKey evita duplicados si la outbox reintenta tras un fallo ambiguo. */
    suspend fun send(
        to: String, subject: String, html: String, text: String, attachments: List<MailAttachment>, idempotencyKey: String,
        fromName: String? = null, replyTo: String? = null,
    )
}

/** Obtiene el correo del comprador desde el XML (comprobante o respuesta de autorización). */
fun interface BuyerEmailExtractor { fun extract(xml: ByteArray): String? }
