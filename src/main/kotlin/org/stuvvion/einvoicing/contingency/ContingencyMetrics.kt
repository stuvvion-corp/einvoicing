package org.stuvvion.einvoicing.contingency

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Métricas Prometheus de la contingencia (expuestas en /actuator/prometheus). Sin etiquetas de tenant (cardinalidad acotada).
 *  einvoicing_contingency_mode                 0 = NORMAL, 1 = CONTINGENCY (circuito abierto)
 *  einvoicing_contingency_open_seconds         segundos con el circuito abierto (0 si NORMAL)
 *  einvoicing_contingency_consecutive_failures fallos de transporte consecutivos
 *  einvoicing_queue_pending_documents          comprobantes sin estado final (SRI + SII)
 *  einvoicing_queue_oldest_pending_seconds     antigüedad del más viejo pendiente
 *  einvoicing_contingency_alerts_total{threshold_min}  alertas disparadas por umbral de antigüedad
 */
@Component
class ContingencyMetrics(private val registry: MeterRegistry, monitor: ContingencyMonitor, clock: Clock) {
    val pending = AtomicLong(0)
    val oldestAgeSeconds = AtomicLong(0)
    private val alerts = ConcurrentHashMap<Long, Counter>()

    init {
        Gauge.builder("einvoicing_contingency_mode") { if (monitor.mode() == SriMode.CONTINGENCY) 1.0 else 0.0 }
            .description("0 = NORMAL, 1 = CONTINGENCY").register(registry)
        Gauge.builder("einvoicing_contingency_open_seconds") { monitor.since()?.let { Duration.between(it, Instant.now(clock)).seconds.toDouble() } ?: 0.0 }
            .description("Segundos con el circuito del SRI abierto").register(registry)
        Gauge.builder("einvoicing_contingency_consecutive_failures") { monitor.consecutiveFailures().toDouble() }
            .description("Fallos de transporte consecutivos hacia el SRI").register(registry)
        Gauge.builder("einvoicing_queue_pending_documents") { pending.get().toDouble() }
            .description("Comprobantes pendientes de autorización (SRI y SII)").register(registry)
        Gauge.builder("einvoicing_queue_oldest_pending_seconds") { oldestAgeSeconds.get().toDouble() }
            .description("Antigüedad del comprobante pendiente más antiguo").register(registry)
    }

    fun alert(thresholdMinutes: Long) {
        alerts.getOrPut(thresholdMinutes) {
            Counter.builder("einvoicing_contingency_alerts_total").tag("threshold_min", thresholdMinutes.toString()).register(registry)
        }.increment()
    }
}