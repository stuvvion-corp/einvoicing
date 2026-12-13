package org.stuvvion.einvoicing.certificate

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.shared.Actor
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * Avisos de caducidad del certificado de firma de cada emisor (umbrales `einvoicing.certificates.alert-days`).
 * Cada aviso: auditoría por tenant (CERTIFICATE_EXPIRING / CERTIFICATE_EXPIRED), log WARN sin datos personales y
 * contador `einvoicing_certificate_expiry_alerts_total{days}`; gauge `einvoicing_certificates_expiring` (≤ menor umbral).
 */
@Component
class CertificateExpiryWatcher(
    private val repo: CertificateExpiryRepository,
    private val audit: AuditLog,
    private val props: EinvoicingProperties,
    private val clock: Clock,
    private val registry: MeterRegistry,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val expiringSoon = AtomicLong(0).also { registry.gauge("einvoicing_certificates_expiring", it) }

    /** Arranca tras ApplicationReadyEvent: Flyway ya migró el esquema (evita BadSqlGrammar al iniciar). */
    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (props.certificates.watchIntervalMinutes <= 0) return
        scope.launch {
            while (isActive) {
                try { check() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("certificados: {}", e.javaClass.simpleName) }
                delay(Duration.ofMinutes(props.certificates.watchIntervalMinutes).toMillis())
            }
        }
    }

    /** Devuelve los avisos emitidos en esta pasada. */
    suspend fun check(): Int {
        val now = Instant.now(clock)
        val thresholds = props.certificates.alertDays.sorted()
        val horizon = now.plus(Duration.ofDays((thresholds.maxOrNull() ?: 0).toLong()))
        val certs = repo.activeExpiringBefore(horizon)
        expiringSoon.set(certs.count { Duration.between(now, it.notAfter).toDays() < (thresholds.minOrNull() ?: 0) }.toLong())
        var emitted = 0
        for (c in certs) {
            val t = CertificateExpiryPolicy.thresholdFor(c.notAfter, now, thresholds, repo.alertedThresholds(c.id)) ?: continue
            if (!repo.markAlerted(c, t)) continue
            emitted++
            val action = if (t == 0) "CERTIFICATE_EXPIRED" else "CERTIFICATE_EXPIRING"
            audit.record(Actor(c.organizationId, "system:certificate-watcher", null, null), action, "issuer", c.issuerId.toString(),
                Outcome.SUCCESS, "certificado ${c.id} vence ${c.notAfter} (umbral $t días)")
            registry.counter("einvoicing_certificate_expiry_alerts_total", "days", t.toString()).increment()
            log.warn("ALERTA certificado: emisor={} certificado={} vence={} umbral={}d", c.issuerId, c.id, c.notAfter, t)
        }
        return emitted
    }

    @PreDestroy fun stop() { scope.cancel() }
}
