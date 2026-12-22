package org.stuvvion.einvoicing.observability.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.observability.domain.*
import org.stuvvion.einvoicing.shared.Actor
import org.stuvvion.einvoicing.shared.Authz
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong

interface ObservabilityRepository {
    suspend fun insertRequests(logs: List<RequestLog>)
    suspend fun documents(org: UUID, from: Instant, to: Instant, environment: Int?): DocumentTotals
    suspend fun authorizationTime(org: UUID, from: Instant, environment: Int?): AuthorizationTime
    suspend fun series(org: UUID, from: Instant, bucket: String, environment: Int?): List<SeriesPoint>
    suspend fun rejections(org: UUID, from: Instant, environment: Int?, limit: Int): List<Rejection>
    suspend fun certificates(org: UUID, now: Instant): List<CertificateHealth>
    suspend fun api(org: UUID, from: Instant, routes: Int): ApiHealth
    suspend fun webhooks(org: UUID, from: Instant): WebhookHealth
    suspend fun requests(org: UUID, from: Instant, status: StatusRange?, before: Long?, limit: Int): List<RequestView>
    suspend fun deliveries(org: UUID, from: Instant, failedOnly: Boolean, before: Long?, limit: Int): List<DeliveryView>
    /** Borra registros anteriores a [before], por lotes. */
    suspend fun prune(before: Instant)
}

/**
 * Cola en memoria entre la petición y la base: registrar nunca espera ni hace fallar una petición. Si la base no da abasto se
 * descartan registros (con aviso en el log), no peticiones.
 */
@Component
class RequestLogBuffer(private val repo: ObservabilityRepository) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val queue = ArrayBlockingQueue<RequestLog>(10_000)
    private val dropped = AtomicLong()

    fun record(entry: RequestLog) { if (!queue.offer(entry)) dropped.incrementAndGet() }

    suspend fun flush(batch: Int = 500) {
        dropped.getAndSet(0).takeIf { it > 0 }?.let { log.warn("observabilidad: {} registros descartados, cola llena", it) }
        do {
            val items = ArrayList<RequestLog>(batch)
            if (queue.drainTo(items, batch) > 0) repo.insertRequests(items)
        } while (items.size == batch)
    }
}

/** Salud de la facturación de una organización. Solo OWNER: incluye el uso de la API y los destinos de webhooks. */
@Service
class ObservabilityService(private val repo: ObservabilityRepository, private val clock: Clock) {

    suspend fun overview(actor: Actor, period: Period, environment: Int?): Overview {
        Authz.requireOwner(actor)
        val org = actor.organizationId
        val env = environment?.takeIf { it == 1 || it == 2 }
        val now = clock.instant()
        val from = now.minus(period.length)
        return Overview(
            period.key, from, repo.documents(org, from, now, env), repo.documents(org, from.minus(period.length), from, env),
            repo.authorizationTime(org, from, env), repo.series(org, from, period.bucket, env), repo.rejections(org, from, env, 10),
            repo.certificates(org, now), repo.api(org, from, 10), repo.webhooks(org, from),
        )
    }

    suspend fun requests(actor: Actor, period: Period, status: StatusRange?, before: Long?, limit: Int): Page<RequestView> {
        Authz.requireOwner(actor)
        return page(limit, { it.id }) { repo.requests(actor.organizationId, clock.instant().minus(period.length), status, before, it) }
    }

    suspend fun deliveries(actor: Actor, period: Period, failedOnly: Boolean, before: Long?, limit: Int): Page<DeliveryView> {
        Authz.requireOwner(actor)
        return page(limit, { it.id }) { repo.deliveries(actor.organizationId, clock.instant().minus(period.length), failedOnly, before, it) }
    }

    private suspend fun <T> page(limit: Int, id: (T) -> Long, load: suspend (Int) -> List<T>): Page<T> {
        val size = limit.coerceIn(1, 200)
        val rows = load(size + 1)
        return Page(rows.take(size), if (rows.size > size) id(rows[size - 1]) else null)
    }
}
