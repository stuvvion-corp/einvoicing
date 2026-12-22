package org.stuvvion.einvoicing.observability.adapter.input

import jakarta.annotation.PreDestroy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.observability.application.ObservabilityRepository
import org.stuvvion.einvoicing.observability.application.RequestLogBuffer
import java.time.Clock
import java.time.Duration

/** Guarda la cola de registros y borra los que superan la retención. */
@Component
class ObservabilityWorker(
    private val buffer: RequestLogBuffer, private val repo: ObservabilityRepository, private val props: EinvoicingProperties, private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        every(props.observability.flushIntervalMs) { buffer.flush() }
        every(Duration.ofHours(6).toMillis()) { repo.prune(clock.instant().minus(Duration.ofDays(props.observability.retentionDays))) }
    }

    private fun every(ms: Long, task: suspend () -> Unit) = scope.launch {
        while (isActive) {
            try { task() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("observabilidad: {}", e.javaClass.simpleName) }
            delay(ms)
        }
    }

    /** Lo pendiente al apagar no se pierde en cada despliegue. */
    @PreDestroy
    fun stop() {
        scope.cancel()
        runBlocking { runCatching { buffer.flush() } }
    }
}
