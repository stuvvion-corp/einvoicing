package org.stuvvion.einvoicing.document.application.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.application.port.input.ProcessDocumentUseCase
import org.stuvvion.einvoicing.document.application.port.output.*
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.document.domain.model.DocumentState.*
import org.stuvvion.einvoicing.document.domain.service.DocumentStateMachine
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.min

/**
 * Envío y conciliación. Regla central: un resultado incierto NUNCA se interpreta como rechazo.
 * Antes de reenviar un documento en estado incierto se CONSULTA la autorización por clave de acceso.
 * Cada paso es idempotente y se puede repetir tras un crash.
 */
@Service
class ProcessDocumentService(
    private val documents: DocumentRepository,
    private val artifacts: ArtifactRepository,
    private val events: EventRepository,
    private val gateway: SriGateway,
    private val usage: UsageReporter,
    private val outbox: OutboxRepository,
    private val tx: TransactionalOperator,
    private val clock: Clock,
    private val props: EinvoicingProperties,
) : ProcessDocumentUseCase {

    private val log = LoggerFactory.getLogger(javaClass)

    override suspend fun process(documentId: UUID, organizationId: UUID) {
        val doc = documents.findById(organizationId, documentId) ?: return
        if (doc.state.terminal) return
        when (doc.state) {
            SIGNED -> submit(doc)
            // SUBMITTING que sobrevive a un crash es tan incierto como un timeout.
            SUBMITTING, SUBMISSION_UNCERTAIN -> reconcileThenMaybeResend(doc)
            SUBMITTED, PROCESSING -> queryAuthorization(doc)
            else -> log.warn("documento {} en estado {} no procesable", doc.id, doc.state)
        }
    }

    private suspend fun submit(doc: FiscalDocument) {
        val signed = artifacts.latest(doc.organizationId, doc.id, "XML_SIGNED")
            ?: return fail(doc, "falta el XML firmado")
        val submitting = move(doc, SUBMITTING, "SUBMIT_STARTED") ?: return // otro worker lo tomó
        when (val r = gateway.receive(doc.environment, signed)) {
            SriReception.Received -> {
                val received = move(submitting, SUBMITTED, "RECEIVED", taxStatus = TaxStatus.RECEIVED,
                    deadline = Instant.now(clock).plus(Duration.ofHours(props.sri.authorizationDeadlineHours))) ?: return
                queryAuthorization(received)
            }
            is SriReception.Returned -> handleReturned(submitting, r)
            is SriReception.Uncertain -> {
                log.warn("recepción incierta doc={} motivo={}", doc.id, r.reason)
                move(submitting, SUBMISSION_UNCERTAIN, "SUBMISSION_UNCERTAIN", error = r.reason, backoff = true)
            }
        }
    }

    private suspend fun reconcileThenMaybeResend(doc: FiscalDocument) {
        when (val a = gateway.authorize(doc.environment, doc.accessKey)) {
            is SriAuthorization.Authorized -> applyAuthorized(doc, a)
            is SriAuthorization.NotAuthorized -> applyNotAuthorized(doc, a)
            SriAuthorization.InProcess -> move(doc, PROCESSING, "IN_PROCESS", taxStatus = TaxStatus.PROCESSING, backoff = true)
            // El SRI no conoce la clave: nunca llegó. Solo ahora es seguro reenviar el MISMO XML firmado.
            SriAuthorization.NotFound -> {
                val signed = artifacts.latest(doc.organizationId, doc.id, "XML_SIGNED") ?: return fail(doc, "falta el XML firmado")
                val submitting = if (doc.state == SUBMITTING) doc else (move(doc, SUBMITTING, "RESUBMIT_STARTED") ?: return)
                when (val r = gateway.receive(doc.environment, signed)) {
                    SriReception.Received -> move(submitting, SUBMITTED, "RECEIVED", taxStatus = TaxStatus.RECEIVED,
                        deadline = Instant.now(clock).plus(Duration.ofHours(props.sri.authorizationDeadlineHours)))
                    is SriReception.Returned -> handleReturned(submitting, r)
                    is SriReception.Uncertain -> move(submitting, SUBMISSION_UNCERTAIN, "SUBMISSION_UNCERTAIN", error = r.reason, backoff = true)
                }
            }
            is SriAuthorization.Uncertain -> {
                // seguimos sin saber: no tocar el estado, solo reprogramar
                reschedule(doc, a.reason)
            }
        }
    }

    private suspend fun queryAuthorization(doc: FiscalDocument) {
        when (val a = gateway.authorize(doc.environment, doc.accessKey)) {
            is SriAuthorization.Authorized -> applyAuthorized(doc, a)
            is SriAuthorization.NotAuthorized -> applyNotAuthorized(doc, a)
            SriAuthorization.InProcess, SriAuthorization.NotFound -> {
                val deadline = doc.deadlineAt
                if (deadline != null && Instant.now(clock).isAfter(deadline)) {
                    // Superó el plazo indicado por el SRI: NO se marca como fallido ni se reemite; se alerta y se sigue consultando.
                    events.append(doc.organizationId, doc.id, "AUTHORIZATION_DEADLINE_EXCEEDED", doc.state, doc.state)
                    log.error("ALERTA doc={} sin autorización pasado el plazo; revisar manualmente en el portal SRI", doc.id)
                }
                if (doc.state != PROCESSING && a == SriAuthorization.InProcess) {
                    move(doc, PROCESSING, "IN_PROCESS", taxStatus = TaxStatus.PROCESSING, backoff = true)
                } else reschedule(doc, null)
            }
            is SriAuthorization.Uncertain -> reschedule(doc, a.reason)
        }
    }

    private suspend fun handleReturned(doc: FiscalDocument, r: SriReception.Returned) {
        val ids = r.messages.mapNotNull { it.id }
        when {
            // 43: clave de acceso ya registrada -> el SRI YA la tiene; es recepción exitosa previa, no un error.
            ids.contains("43") -> move(doc, SUBMITTED, "ALREADY_REGISTERED", taxStatus = TaxStatus.RECEIVED,
                deadline = Instant.now(clock).plus(Duration.ofHours(props.sri.authorizationDeadlineHours)))
            // 70: en procesamiento -> NO reenviar, NO generar otra clave; solo consultar.
            ids.contains("70") -> move(doc, PROCESSING, "IN_PROCESS", taxStatus = TaxStatus.PROCESSING, backoff = true)
            else -> {
                val text = r.messages.joinToString("; ") { "${it.id}:${it.message} ${it.additional ?: ""}".trim() }
                move(doc, RETURNED, "RETURNED", taxStatus = TaxStatus.RETURNED, error = text.take(2000))
            }
        }
    }

    private suspend fun applyAuthorized(doc: FiscalDocument, a: SriAuthorization.Authorized) {
        tx.executeAndAwait {
            artifacts.save(doc.organizationId, doc.id, "XML_AUTHORIZED", a.xml)
            DocumentStateMachine.require(doc.state, AUTHORIZED)
            val updated = doc.copy(state = AUTHORIZED, taxStatus = TaxStatus.AUTHORIZED, authorizationNumber = a.number,
                authorizedAt = a.at, nextAttemptAt = null, lastError = null, version = doc.version + 1, updatedAt = Instant.now(clock))
            if (documents.updateState(updated, doc.version)) {
                events.append(doc.organizationId, doc.id, "AUTHORIZED", doc.state, AUTHORIZED)
                outbox.enqueue(doc.organizationId, OutboxTopics.WEBHOOK_DOCUMENT, doc.id)
                outbox.enqueue(doc.organizationId, OutboxTopics.EMAIL_DOCUMENT, doc.id)
            }
        }
        // Reporte de consumo FUERA de la transacción: un fallo de Management no revierte una autorización ya obtenida.
        runCatching { usage.reportAuthorized(doc.organizationId, doc.id) }
            .onFailure {
                log.warn("consumo pendiente doc={}: {}", doc.id, it.javaClass.simpleName)
                outbox.enqueue(doc.organizationId, OutboxTopics.USAGE_REPORT, doc.id, Instant.now(clock).plusSeconds(60))
            }
    }

    private suspend fun applyNotAuthorized(doc: FiscalDocument, a: SriAuthorization.NotAuthorized) {
        val text = a.messages.joinToString("; ") { "${it.id}:${it.message} ${it.additional ?: ""}".trim() }
        move(doc, NOT_AUTHORIZED, "NOT_AUTHORIZED", taxStatus = TaxStatus.NOT_AUTHORIZED, error = text.take(2000))
    }

    private suspend fun fail(doc: FiscalDocument, reason: String) {
        move(doc, FAILED, "FAILED", error = reason)
    }

    private suspend fun reschedule(doc: FiscalDocument, error: String?) {
        val updated = doc.copy(attempts = doc.attempts + 1, nextAttemptAt = Instant.now(clock).plus(backoff(doc.attempts + 1)),
            lastError = error ?: doc.lastError, version = doc.version + 1, updatedAt = Instant.now(clock))
        documents.updateState(updated, doc.version)
    }

    /** Transición validada con evento y versión optimista. Devuelve null si otro proceso ganó la carrera. */
    private suspend fun move(
        doc: FiscalDocument, to: DocumentState, event: String,
        taxStatus: TaxStatus = doc.taxStatus, error: String? = null, backoff: Boolean = false, deadline: Instant? = doc.deadlineAt,
    ): FiscalDocument? = tx.executeAndAwait {
        DocumentStateMachine.require(doc.state, to)
        val now = Instant.now(clock)
        val attempts = if (backoff) doc.attempts + 1 else doc.attempts
        val next = when {
            to.terminal -> null
            backoff -> now.plus(backoff(attempts))
            to == SUBMITTED -> now.plus(Duration.ofSeconds(5))
            else -> now
        }
        val updated = doc.copy(state = to, taxStatus = taxStatus, lastError = error ?: doc.lastError, attempts = attempts,
            nextAttemptAt = next, deadlineAt = deadline, version = doc.version + 1, updatedAt = now)
        if (documents.updateState(updated, doc.version)) {
            events.append(doc.organizationId, doc.id, event, doc.state, to, detail = error)
            if (to == NOT_AUTHORIZED || to == RETURNED) outbox.enqueue(doc.organizationId, OutboxTopics.WEBHOOK_DOCUMENT, doc.id)
            updated
        } else null
    }

    private fun backoff(attempt: Int): Duration =
        Duration.ofSeconds(min(3600L, 30L shl min(attempt, 7).coerceAtLeast(0)))
}
