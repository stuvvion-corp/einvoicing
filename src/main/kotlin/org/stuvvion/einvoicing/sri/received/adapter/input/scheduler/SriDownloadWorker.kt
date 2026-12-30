package org.stuvvion.einvoicing.sri.received.adapter.input.scheduler

import jakarta.annotation.PreDestroy
import kotlinx.coroutines.CancellationException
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
import org.stuvvion.einvoicing.sri.received.application.SriDownloadService

@Component
class SriDownloadWorker(private val downloads: SriDownloadService) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        scope.launch {
            while (isActive) {
                val worked = try {
                    downloads.processNext()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.error("worker de descargas SRI falló: {}", e.javaClass.simpleName)
                    false
                }
                delay(if (worked) 1_000 else 15_000)
            }
        }
    }

    @PreDestroy
    fun stop() = scope.cancel()
}
