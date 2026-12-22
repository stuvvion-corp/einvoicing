package org.stuvvion.einvoicing.webhook

import com.fasterxml.jackson.annotation.JsonInclude
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.*
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.document.adapter.output.vault.CertificateVault
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.application.port.output.WebhookNotifier
import org.stuvvion.einvoicing.shared.Actor
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.NotFoundException
import tools.jackson.databind.json.JsonMapper
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

data class WebhookEndpoint(val id: UUID, val organizationId: UUID, val url: String, val secretSealed: ByteArray, val active: Boolean)

interface WebhookEndpointRepository {
    suspend fun insert(e: WebhookEndpoint)
    suspend fun list(org: UUID): List<WebhookEndpoint>
    suspend fun delete(org: UUID, id: UUID): Boolean
}

/** Envío HTTP aislado para poder probar el servicio sin red. Devuelve el código HTTP. */
fun interface WebhookSender { suspend fun post(url: String, body: ByteArray, signature: String, eventId: String): Int }

/** Un intento de entrega. [status] es null si no hubo respuesta HTTP; [error] es la clase del fallo. */
data class WebhookDelivery(
    val organizationId: UUID, val endpointId: UUID, val eventId: String, val eventType: String, val documentId: UUID,
    val status: Int?, val error: String?, val durationMs: Int, val createdAt: Instant,
)
fun interface WebhookDeliveryLog { suspend fun record(delivery: WebhookDelivery) }

@Repository
class R2dbcWebhookEndpointRepository(private val db: DatabaseClient) : WebhookEndpointRepository {
    override suspend fun insert(e: WebhookEndpoint) {
        db.sql("INSERT INTO einvoicing.webhook_endpoint (id, organization_id, url, secret_sealed, active) VALUES (:i,:o,:u,:s,true)")
            .bind("i", e.id).bind("o", e.organizationId).bind("u", e.url).bind("s", e.secretSealed).fetch().rowsUpdated().awaitSingle()
    }
    override suspend fun list(org: UUID): List<WebhookEndpoint> =
        db.sql("SELECT id, organization_id, url, secret_sealed, active FROM einvoicing.webhook_endpoint WHERE organization_id = :o AND active ORDER BY created_at")
            .bind("o", org).map { r -> WebhookEndpoint(r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!,
                r.get("url", String::class.java)!!, r.get("secret_sealed", ByteArray::class.java)!!, true) }.all().asFlow().toList()
    override suspend fun delete(org: UUID, id: UUID): Boolean =
        db.sql("UPDATE einvoicing.webhook_endpoint SET active = false WHERE organization_id = :o AND id = :i AND active")
            .bind("o", org).bind("i", id).fetch().rowsUpdated().awaitSingle() > 0
}

@Component
class HttpWebhookSender(builder: WebClient.Builder) : WebhookSender {
    private val http = builder.build()
    override suspend fun post(url: String, body: ByteArray, signature: String, eventId: String): Int =
        http.post().uri(url).contentType(MediaType.APPLICATION_JSON)
            .header("Stuvfact-Signature", signature).header("Stuvfact-Event-Id", eventId).bodyValue(body)
            .exchangeToMono { r -> r.releaseBody().thenReturn(r.statusCode().value()) }
            .timeout(Duration.ofSeconds(10)).awaitSingle()
}

@JsonInclude(JsonInclude.Include.NON_NULL)
data class WebhookEvent(
    val id: String, val type: String, val documentId: UUID, val documentType: String, val state: String,
    val accessKey: String, val authorizationNumber: String?, val authorizedAt: String?, val error: String?,
)

data class CreatedWebhook(val id: UUID, val url: String, val secret: String)
data class WebhookView(val id: UUID, val url: String)

@Service
class WebhookService(
    private val repo: WebhookEndpointRepository,
    private val documents: DocumentRepository,
    private val vault: CertificateVault,
    private val sender: WebhookSender,
    private val clock: Clock,
    private val audit: AuditLog,
    private val deliveries: WebhookDeliveryLog,
) : WebhookNotifier {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()
    private val rnd = SecureRandom()
    private val maxEndpoints = 10

    /** El secreto se devuelve UNA sola vez; después solo existe sellado. */
    suspend fun create(actor: Actor, rawUrl: String): CreatedWebhook {
        Authz.requireOwner(actor)
        val u = WebhookUrlPolicy.validateSyntax(rawUrl)
        withContext(Dispatchers.IO) { WebhookUrlPolicy.requirePublic(u) }
        if (repo.list(actor.organizationId).size >= maxEndpoints) throw org.stuvvion.einvoicing.shared.ConflictException("máximo $maxEndpoints webhooks por organización")
        val id = UUID.randomUUID()
        val secret = "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(rnd::nextBytes))
        repo.insert(WebhookEndpoint(id, actor.organizationId, u.toString(), vault.seal(secret.toByteArray(Charsets.UTF_8), actor.organizationId, id), true))
        audit.record(actor, "WEBHOOK_CREATE", "webhook_endpoint", id.toString(), Outcome.SUCCESS)
        return CreatedWebhook(id, u.toString(), secret)
    }

    suspend fun list(org: UUID) = repo.list(org).map { WebhookView(it.id, it.url) }

    suspend fun delete(actor: Actor, id: UUID) {
        Authz.requireOwner(actor)
        if (!repo.delete(actor.organizationId, id)) throw NotFoundException("webhook no encontrado")
        audit.record(actor, "WEBHOOK_DELETE", "webhook_endpoint", id.toString(), Outcome.SUCCESS)
    }

    override suspend fun notifyDocument(org: UUID, documentId: UUID) {
        val endpoints = repo.list(org)
        if (endpoints.isEmpty()) return
        val d = documents.findById(org, documentId) ?: return
        val ev = WebhookEvent(
            id = "evt_${d.id}_${d.version}", type = "document.${d.state.name.lowercase()}", documentId = d.id, documentType = d.type.name,
            state = d.state.name, accessKey = d.accessKey.value, authorizationNumber = d.authorizationNumber,
            authorizedAt = d.authorizedAt?.toString(), error = d.lastError?.take(500),
        )
        val body = mapper.writeValueAsBytes(ev)
        var failed = 0
        for (e in endpoints) {
            val start = System.nanoTime()
            val result = runCatching {
                withContext(Dispatchers.IO) { WebhookUrlPolicy.requirePublic(java.net.URI(e.url)) } // re-valida: el DNS pudo cambiar
                val secret = vault.open(e.secretSealed, org, e.id)
                val sig = WebhookSigner.sign(secret, clock.instant().epochSecond, body)
                sender.post(e.url, body, sig, ev.id)
            }
            // El registro es informativo: si falla no debe provocar otra entrega.
            runCatching {
                deliveries.record(WebhookDelivery(org, e.id, ev.id, ev.type, documentId, result.getOrNull(), result.exceptionOrNull()?.javaClass?.simpleName,
                    ((System.nanoTime() - start) / 1_000_000).toInt(), clock.instant()))
            }.onFailure { log.warn("entrega de webhook sin registrar: {}", it.javaClass.simpleName) }
            if (result.getOrNull() !in 200..299) { failed++; log.warn("webhook {} no entregado (doc={})", e.id, documentId) }
        }
        if (failed > 0) error("$failed webhook(s) sin entregar") // la outbox reintenta con backoff; el receptor deduplica por Stuvfact-Event-Id
    }
}

data class WebhookRequest(@field:NotBlank @field:Size(max = 500) val url: String)

@RestController
@RequestMapping("/api/v1/webhooks")
class WebhookController(private val svc: WebhookService) {
    @GetMapping suspend fun list(@AuthenticationPrincipal jwt: Jwt) = svc.list(Authz.actor(jwt).organizationId)

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody r: WebhookRequest) = svc.create(Authz.actor(jwt), r.url)

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = svc.delete(Authz.actor(jwt), id)
}
