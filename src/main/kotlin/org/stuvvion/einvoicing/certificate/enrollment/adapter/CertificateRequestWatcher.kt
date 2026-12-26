package org.stuvvion.einvoicing.certificate.enrollment.adapter

import io.micrometer.core.instrument.MeterRegistry
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.certificate.CertificateProviderPort
import org.stuvvion.einvoicing.certificate.enrollment.application.CertificateRequestService
import java.util.concurrent.atomic.AtomicReference

/** Sigue las solicitudes abiertas y publica el saldo (gauge `einvoicing_uanacredits_balance`). Cada solicitud se consulta como máximo cada 30 min. */
@Component
@ConditionalOnProperty("einvoicing.uanataca.enabled", havingValue = "true")
class CertificateRequestWatcher(private val service: CertificateRequestService, private val provider: CertificateProviderPort, registry: MeterRegistry) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val balance = AtomicReference(Double.NaN)

    init { registry.gauge("einvoicing_uanacredits_balance", balance) { it.get() } }

    @EventListener(ApplicationReadyEvent::class) fun start() { // tras migrar Flyway
        scope.launch { every(TICK_MS) { service.poll() } }
        scope.launch { every(CertificateRequestService.POLL_EVERY.toMillis()) { balance.set(provider.balance().toDouble()) } }
    }

    private suspend fun every(ms: Long, block: suspend () -> Unit) {
        while (currentCoroutineContext().isActive) {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("solicitudes de certificado: {}", e.javaClass.simpleName) }
            delay(ms)
        }
    }

    @PreDestroy fun stop() { scope.cancel() }
    private companion object { const val TICK_MS = 5 * 60 * 1000L }
}
