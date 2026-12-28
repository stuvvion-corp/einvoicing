package org.stuvvion.einvoicing.sri.received.adapter.input.scheduler

import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.sri.received.application.SriReceivedSyncService

/** Worker durable: las solicitudes PENDING sobreviven reinicios y se reclaman con SKIP LOCKED. */
@Component
class SriReceivedSyncWorker(
    private val sync: SriReceivedSyncService,
    private val props: EinvoicingProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrency = Semaphore(props.sri.maxConcurrentCalls.coerceAtLeast(1))

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        scope.launch {
            while (isActive) {
                try {
                    var processed = 0
                    while (processed < props.outbox.batchSize && isActive) {
                        val id = sync.claimNext() ?: break
                        launch {
                            runCatching { concurrency.withPermit { sync.process(id) } }
                                .onFailure { log.error("falló sync SRI id={}: {}", id, it.javaClass.simpleName) }
                        }
                        processed++
                    }
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) { log.error("worker SRI falló: {}", e.javaClass.simpleName) }
                delay(props.outbox.pollIntervalMs)
            }
        }
    }

    @PreDestroy
    fun stop() { scope.cancel() }
}
