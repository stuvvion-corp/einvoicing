package org.stuvvion.einvoicing.contingency

import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.config.EinvoicingProperties
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * (1) Al recuperarse el SRI adelanta los reintentos de toda la cola. (2) Alertas por antigüedad de la cola:
 * el SRI procesa/autoriza en un máximo de 24 h (ficha 2.34 §5.12/§7.5) y exige transmisión inmediata; cada umbral
 * (config `einvoicing.contingency.alert-after-minutes`) alerta una sola vez hasta que la cola se vacía.
 * Las alertas son logs ALERTA + contador Prometheus `einvoicing_contingency_alerts_total`; reglas en ops/prometheus/contingency-alerts.yml.
 */
@Component
class ContingencyWatcher(
    private val monitor: ContingencyMonitor,
    private val repo: ContingencyRepository,
    private val props: EinvoicingProperties,
    private val clock: Clock,
    private val metrics: ContingencyMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val alerted = mutableSetOf<Long>()

    /** Arranca tras ApplicationReadyEvent: Flyway ya migró el esquema (evita BadSqlGrammar al iniciar). */
    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        monitor.onRecovery {
            scope.launch {
                val n = repo.pullForward(Instant.now(clock))
                log.info("SRI recuperado: {} documento(s) pendientes adelantados para transmisión inmediata", n)
            }
        }
        scope.launch {
            while (isActive) {
                try { check() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("watcher: {}", e.javaClass.simpleName) }
                delay(props.contingency.watchIntervalSeconds * 1000)
            }
        }
    }

    internal suspend fun check() {
        val oldest = repo.globalOldestPending()
        metrics.pending.set(repo.globalPendingCount())
        if (oldest == null) { alerted.clear(); metrics.oldestAgeSeconds.set(0); return }
        metrics.oldestAgeSeconds.set(Duration.between(oldest, Instant.now(clock)).seconds)
        val ageMin = Duration.between(oldest, Instant.now(clock)).toMinutes()
        props.contingency.alertAfterMinutes.sorted().filter { ageMin >= it && alerted.add(it) }.forEach {
            metrics.alert(it)
            log.error("ALERTA contingencia: hay comprobantes sin autorizar con {} min de antigüedad (umbral {} min). Modo SRI={}", ageMin, it, monitor.mode())
        }
    }

    @PreDestroy fun stop() { scope.cancel() }
}
