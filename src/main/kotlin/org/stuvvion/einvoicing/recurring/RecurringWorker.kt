package org.stuvvion.einvoicing.recurring

import jakarta.annotation.PreDestroy
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/** Revisa cada 15 minutos las facturas recurrentes vencidas. */
@Component
class RecurringWorker(private val service: RecurringService) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        scope.launch {
            while (isActive) {
                try { service.runDue() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.error("ciclo de recurrentes falló: {}", e.javaClass.simpleName) }
                delay(15 * 60_000L)
            }
        }
    }

    @PreDestroy
    fun stop() { scope.cancel() }
}
