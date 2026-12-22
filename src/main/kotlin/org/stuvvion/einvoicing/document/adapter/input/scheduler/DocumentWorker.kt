package org.stuvvion.einvoicing.document.adapter.input.scheduler

import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.application.port.input.ProcessDocumentUseCase
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.application.port.output.OutboxRepository
import org.stuvvion.einvoicing.document.application.port.output.OutboxTopics
import org.stuvvion.einvoicing.document.application.port.output.UsageReporter
import org.stuvvion.einvoicing.document.application.port.output.WebhookNotifier
import org.stuvvion.einvoicing.document.application.port.output.DocumentMailer
import java.time.Clock
import java.time.Instant
import kotlin.math.min

/**
 * Bucle de fondo (no bloquea el event loop: corre en su propio scope). Procesa documentos vencidos y la outbox.
 * Varias instancias son seguras: los repositorios arriendan filas con FOR UPDATE SKIP LOCKED.
 */
@Component
class DocumentWorker(
    private val documents: DocumentRepository,
    private val process: ProcessDocumentUseCase,
    private val outbox: OutboxRepository,
    private val usage: UsageReporter,
    private val webhooks: WebhookNotifier,
    private val mailer: DocumentMailer,
    private val props: EinvoicingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Arranca tras ApplicationReadyEvent: Flyway ya migró el esquema (evita BadSqlGrammar al iniciar). */
    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        scope.launch {
            while (isActive) {
                try {
                    val now = Instant.now(clock)
                    documents.claimDue(now, props.outbox.batchSize).forEach { d ->
                        launch { runCatching { process.process(d.id, d.organizationId) }
                            .onFailure { log.error("fallo procesando doc={}: {}", d.id, it.javaClass.simpleName) } }
                    }
                    outbox.claim(props.outbox.batchSize, now).forEach { item ->
                        runCatching {
                            when (item.topic) {
                                OutboxTopics.USAGE_REPORT -> usage.reportAuthorized(item.organizationId, item.aggregateId)
                                OutboxTopics.WEBHOOK_DOCUMENT -> webhooks.notifyDocument(item.organizationId, item.aggregateId)
                                OutboxTopics.EMAIL_DOCUMENT -> mailer.mailAuthorized(item.organizationId, item.aggregateId)
                                else -> log.warn("topic de outbox desconocido: {}", item.topic)
                            }
                            outbox.markDone(item.id)
                        }.onFailure {
                            outbox.markFailed(item.id, it.javaClass.simpleName, now.plusSeconds(min(3600L, 30L shl min(item.attempts, 7))))
                        }
                    }
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) { log.error("ciclo del worker falló: {}", e.javaClass.simpleName) }
                delay(props.outbox.pollIntervalMs)
            }
        }
    }

    @PreDestroy
    fun stop() { scope.cancel() }
}
