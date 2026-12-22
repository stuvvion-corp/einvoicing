package org.stuvvion.einvoicing.voucher.application

import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.document.application.port.output.EventRepository
import org.stuvvion.einvoicing.voucher.domain.VoidStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * Automatización propia (el SRI no expone API de anulación): cada ciclo (1) vence las solicitudes no presentadas cuyo plazo pasó,
 * recomendando nota de crédito, y (2) avisa una sola vez de las que vencen en ≤2 días. Los avisos son logs ALERTA (integrar con
 * Alertmanager, ver docs/14). Es seguro con varias instancias: el vencimiento usa actualización optimista por versión.
 */
@Component
class VoidRequestWatcher(
    private val requests: VoidRequestRepository,
    private val events: EventRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val zone = ZoneId.of("America/Guayaquil")

    @EventListener(ApplicationReadyEvent::class) fun start() { // tras migrar Flyway
        scope.launch {
            while (isActive) {
                try { runOnce() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("void watcher: {}", e.javaClass.simpleName) }
                delay(15 * 60 * 1000L)
            }
        }
    }

    internal suspend fun runOnce() {
        val today = Instant.now(clock).atZone(zone).toLocalDate()
        requests.findExpired(today, 100).forEach { r ->
            val next = r.moveTo(VoidStatus.EXPIRED, Instant.now(clock))
            if (requests.update(next, r.version)) {
                events.append(r.organizationId, r.documentId, "VOID_EXPIRED", null, null, detail = "venció el plazo ${r.deadline}; emitir nota de crédito")
                log.warn("anulación vencida request={} doc={}: corresponde nota de crédito", r.id, r.documentId)
            }
        }
        requests.findDueSoon(today, 2, 100).forEach { r ->
            log.error("ALERTA anulación: la solicitud {} del documento {} vence el {} y aún no se presentó en el SRI", r.id, r.documentId, r.deadline)
            requests.markReminded(r.id)
        }
    }

    @PreDestroy fun stop() { scope.cancel() }
}
