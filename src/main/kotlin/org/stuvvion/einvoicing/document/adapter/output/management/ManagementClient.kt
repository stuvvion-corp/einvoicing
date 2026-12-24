package org.stuvvion.einvoicing.document.adapter.output.management

import com.github.benmanes.caffeine.cache.Caffeine
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.application.port.output.AccessLevel
import org.stuvvion.einvoicing.document.application.port.output.PlanAccess
import org.stuvvion.einvoicing.document.application.port.output.EntitlementsPort
import org.stuvvion.einvoicing.document.application.port.output.PlanLimits
import org.stuvvion.einvoicing.document.application.port.output.UsageReporter
import org.stuvvion.einvoicing.shared.EntitlementDeniedException
import org.stuvvion.einvoicing.shared.UpstreamUnavailableException
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Único canal hacia Management (control plane). Autentica con cuenta de servicio (client_credentials, token de 5 min).
 * Esta app NO tiene login, registro, emisión de JWT ni facturación propia: plan, pagos y consumo viven en Management.
 * ESTADO: escrito contra docs/SERVICE_ACCOUNTS.md y los DTO reales de Management; no probado de extremo a extremo.
 * Llaves de grant usadas (PROPUESTAS; deben crearse en Management para app_key stuvfact): module.einvoicing (BOOLEAN).
 */
@Component
class ManagementClient(private val props: EinvoicingProperties) : EntitlementsPort, UsageReporter, org.stuvvion.einvoicing.session.application.SsoValidator {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = WebClient.builder().baseUrl(props.management.baseUrl).build()
    private val tokenLock = Mutex()
    @Volatile private var token: Pair<String, Instant>? = null

    private data class Snapshot(val level: AccessLevel, val reason: String?, val limits: PlanLimits = PlanLimits())
    private val cache = Caffeine.newBuilder().maximumSize(10_000)
        .expireAfterWrite(Duration.ofSeconds(props.management.entitlementsCacheSeconds)).build<UUID, Snapshot>()

    private val operable = setOf("TRIAL", "ACTIVE", "PAST_DUE") // SubscriptionStatus.isOperable de Management
    private val lapsed = setOf("SUSPENDED", "CANCELED")

    private suspend fun snapshot(org: UUID): Snapshot = cache.getIfPresent(org) ?: fetch(org).also { cache.put(org, it) }

    override suspend fun limits(org: UUID): PlanLimits = snapshot(org).limits

    override suspend fun access(org: UUID): PlanAccess = snapshot(org).let { PlanAccess(it.level, it.reason) }

    override suspend fun requireInvoicing(org: UUID) {
        val snap = snapshot(org)
        if (snap.level != AccessLevel.FULL) throw EntitlementDeniedException(snap.reason ?: "el plan no incluye facturación electrónica")
    }

    private suspend fun fetch(org: UUID): Snapshot = try {
        val bearer = bearer()
        val node = http.get().uri { it.path("/api/v1/organizations/{org}/entitlements").queryParam("appKey", props.management.appKey).build(org) }
            .headers { it.setBearerAuth(bearer) }
            .retrieve().bodyToMono(JsonNode::class.java).awaitSingle()
        val status = node.path("status").asString("")
        val enabled = node.path("grants").any { it.path("key").asString("") == "module.einvoicing" && it.path("boolValue").asBoolean(false) }
        when {
            status in lapsed -> Snapshot(AccessLevel.READ_ONLY, "suscripción no operable: $status")
            status !in operable -> Snapshot(AccessLevel.NONE, "suscripción no operable: $status")
            !enabled -> Snapshot(AccessLevel.NONE, "el plan no incluye module.einvoicing")
            // Un límite que el plan no define no restringe.
            else -> Snapshot(AccessLevel.FULL, null, PlanLimits(node.limit("einvoicing.issuers.max"), node.limit("einvoicing.emission_points.max"), node.limit("einvoicing.documents.monthly")))
        }
    } catch (e: org.springframework.web.reactive.function.client.WebClientResponseException) {
        if (e.statusCode.value() == 404) Snapshot(AccessLevel.NONE, "la organización no tiene suscripción a stuvfact")
        else failClosed(e)
    } catch (e: Exception) {
        failClosed(e)
    }

    private fun JsonNode.limit(key: String): Long? =
        path("grants").firstOrNull { it.path("key").asString("") == key }?.path("intValue")?.takeIf { it.isNumber }?.asLong()

    private fun failClosed(e: Exception): Snapshot {
        log.warn("Management no disponible para entitlements: {}", e.javaClass.simpleName)
        if (props.management.failClosed) throw UpstreamUnavailableException("no se pudo verificar el plan en Management")
        return Snapshot(AccessLevel.FULL, null)
    }

    override suspend fun reportAuthorized(org: UUID, documentId: UUID) {
        val body = mapOf("events" to listOf(mapOf(
            "eventId" to documentId.toString(), "organizationId" to org, "appKey" to props.management.appKey,
            "metric" to "einvoicing.documents.authorized", "kind" to "USAGE", "quantity" to 1, "unit" to "document",
            "occurredAt" to Instant.now().toString(), "correlationId" to documentId.toString().take(64), "schemaVersion" to 1,
        )))
        val bearer = bearer()
        http.post().uri("/api/v1/usage/events").headers { it.setBearerAuth(bearer) }
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body)
            .retrieve().toBodilessEntity().awaitSingleOrNull()
    }

    /** Canjea el código SSO (60 s, un solo uso) en Management: POST /api/v1/tenant/sso/validate con scope tenant:sso:validate. */
    override suspend fun validate(code: String, state: String?): org.stuvvion.einvoicing.session.application.SsoIdentity {
        val bearer = bearer()
        val body = if (state.isNullOrBlank()) mapOf("code" to code) else mapOf("code" to code, "state" to state)
        val n = try {
            http.post().uri("/api/v1/tenant/sso/validate").headers { it.setBearerAuth(bearer) }.contentType(MediaType.APPLICATION_JSON).bodyValue(body)
                .retrieve().bodyToMono(JsonNode::class.java).awaitSingle()
        } catch (e: org.springframework.web.reactive.function.client.WebClientResponseException) {
            if (e.statusCode.is4xxClientError) throw org.stuvvion.einvoicing.shared.ForbiddenException("código SSO inválido o vencido; vuelva a abrir la app desde Management")
            throw UpstreamUnavailableException("Management respondió ${e.statusCode.value()} al validar el acceso")
        } catch (e: Exception) {
            throw UpstreamUnavailableException("no se pudo contactar a Management para validar el acceso")
        }
        return org.stuvvion.einvoicing.session.application.SsoIdentity(
            userId = UUID.fromString(n.path("userId").asString("")), email = n.path("email").asString(""), displayName = n.path("displayName").asString(""),
            role = n.path("role").asString(""), organizationId = UUID.fromString(n.path("organizationId").asString("")),
            organizationName = n.path("organizationName").asString(""), appKey = n.path("appKey").asString(""),
            subscriptionStatus = n.path("subscriptionStatus").asString(""),
        )
    }

    private suspend fun bearer(): String {
        token?.takeIf { it.second.isAfter(Instant.now().plusSeconds(30)) }?.let { return it.first }
        return tokenLock.withLock {
            token?.takeIf { it.second.isAfter(Instant.now().plusSeconds(30)) }?.let { return it.first }
            val node = http.post().uri(props.management.tokenUrl)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("grant_type", "client_credentials")
                    .with("client_id", props.management.clientId).with("client_secret", props.management.clientSecret)
                    .with("scope", "entitlements:read usage:write tenant:sso:validate"))
                .retrieve().bodyToMono(JsonNode::class.java).awaitSingle()
            val t = node.path("access_token").asString("")
            require(t.isNotBlank()) { "Management no devolvió access_token" }
            token = t to Instant.now().plusSeconds(node.path("expires_in").asLong(300))
            t
        }
    }
}
