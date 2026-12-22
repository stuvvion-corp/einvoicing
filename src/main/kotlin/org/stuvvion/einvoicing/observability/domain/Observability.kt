package org.stuvvion.einvoicing.observability.domain

import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.util.UUID

enum class Period(val key: String, val length: Duration, val bucket: String) {
    DAY("24h", Duration.ofDays(1), "hour"),
    WEEK("7d", Duration.ofDays(7), "day"),
    MONTH("30d", Duration.ofDays(30), "day");

    companion object {
        fun of(raw: String?): Period = if (raw.isNullOrBlank()) WEEK else entries.firstOrNull { it.key == raw }
            ?: throw ValidationException(listOf("period debe ser ${entries.joinToString { it.key }}"))
    }
}

/** Una petición ya terminada. Guarda el patrón de la ruta, no la ruta: esta puede llevar una identificación o una clave de acceso. */
data class RequestLog(
    val organizationId: UUID, val requestId: UUID, val method: String, val route: String, val status: Int, val durationMs: Int,
    val errorCode: String?, val userAgent: String?, val createdAt: Instant,
)

/** `4xx`, `5xx` o un código concreto. */
data class StatusRange(val from: Int, val to: Int) {
    companion object {
        fun of(raw: String?): StatusRange? {
            if (raw.isNullOrBlank()) return null
            if (raw.length == 3 && raw[0] in '1'..'5' && raw.endsWith("xx", ignoreCase = true)) return (raw[0].digitToInt() * 100).let { StatusRange(it, it + 99) }
            val code = raw.toIntOrNull()?.takeIf { it in 100..599 } ?: throw ValidationException(listOf("status debe ser un código HTTP o una clase como 5xx"))
            return StatusRange(code, code)
        }
    }
}

data class DocumentTotals(val total: Long, val authorized: Long, val rejected: Long, val failed: Long, val inProgress: Long) {
    /** Porcentaje autorizado entre los que ya tienen respuesta del SRI; null si ninguno la tiene. */
    val authorizationRate: BigDecimal? get() = percentage(authorized, authorized + rejected)
}

data class AuthorizationTime(val p50Seconds: Long?, val p95Seconds: Long?)
data class SeriesPoint(val at: Instant, val total: Long, val authorized: Long, val rejected: Long)
data class Rejection(val code: String?, val message: String, val count: Long)
data class CertificateHealth(val issuerId: UUID, val legalName: String, val notAfter: Instant, val daysLeft: Long)
data class RouteStats(val method: String, val route: String, val requests: Long, val errors: Long, val p95Ms: Long)
data class ApiHealth(val requests: Long, val errors4xx: Long, val errors5xx: Long, val p50Ms: Long, val p95Ms: Long, val routes: List<RouteStats>)
data class WebhookHealth(val attempts: Long, val failed: Long, val p95Ms: Long)

data class Overview(
    val period: String, val from: Instant, val documents: DocumentTotals, val previous: DocumentTotals, val authorizationTime: AuthorizationTime,
    val series: List<SeriesPoint>, val rejections: List<Rejection>, val certificates: List<CertificateHealth>, val api: ApiHealth, val webhooks: WebhookHealth,
)

data class RequestView(
    val id: Long, val requestId: UUID, val method: String, val route: String, val status: Int, val durationMs: Int,
    val errorCode: String?, val userAgent: String?, val createdAt: Instant,
)
data class DeliveryView(
    val id: Long, val endpointId: UUID, val url: String?, val eventId: String, val eventType: String, val documentId: UUID,
    val status: Int?, val error: String?, val durationMs: Int, val createdAt: Instant,
)
data class Page<T>(val items: List<T>, val nextBefore: Long?)

fun percentage(part: Long, whole: Long): BigDecimal? =
    if (whole == 0L) null else BigDecimal(part * 100).divide(BigDecimal(whole), 1, RoundingMode.HALF_UP)
