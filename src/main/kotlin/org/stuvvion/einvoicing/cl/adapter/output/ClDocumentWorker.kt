package org.stuvvion.einvoicing.cl.adapter.output

import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.cl.application.ClProcessService

/** Bucle de fondo del módulo Chile (solo si einvoicing.chile.enabled=true). Seguro con varias instancias: claimDue arrienda filas. */
@Component
@ConditionalOnProperty("einvoicing.chile.enabled", havingValue = "true")
class ClDocumentWorker(private val process: ClProcessService) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @EventListener(ApplicationReadyEvent::class) fun start() { // tras migrar Flyway
        scope.launch {
            while (isActive) {
                try { process.processDue() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("worker Chile: {}", e.javaClass.simpleName) }
                delay(5000)
            }
        }
    }
    @PreDestroy fun stop() { scope.cancel() }
}
