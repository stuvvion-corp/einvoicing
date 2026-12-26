package org.stuvvion.einvoicing.certificate.enrollment.adapter

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.stuvvion.einvoicing.certificate.*
import org.stuvvion.einvoicing.certificate.enrollment.application.*
import org.stuvvion.einvoicing.config.EinvoicingProperties
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.UUID

/**
 * Uanataca Ecuador, "APIs de integración Módulo Precompra v1.1"
 * (https://namirial.atlassian.net/wiki/spaces/BES/pages/1408434222, leída el 2026-12-26).
 * ESTADO: escrito contra esa documentación y probado con un servidor simulado; NO verificado contra api-test (faltan credenciales).
 * Fuera de alcance: productos con token físico, ofertas y renovación (`renewalUuid` sin semántica documentada).
 */
@Component
@ConditionalOnProperty("einvoicing.uanataca.enabled", havingValue = "true")
class UanatacaPrecompraClient(props: EinvoicingProperties) : CertificateProviderPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val cfg = props.uanataca
    private val timeout = Duration.ofMillis(cfg.timeoutMs)
    private val json = JsonMapper.builder().build()
    private val http: WebClient
    private val tokenLock = Mutex()
    @Volatile private var token: Pair<String, Instant>? = null

    init {
        val uri = URI(cfg.baseUrl)
        require(uri.scheme == "https" || uri.host in setOf("127.0.0.1", "localhost")) { "UANATACA_BASE_URL debe ser https" }
        require(cfg.username.isNotBlank() && cfg.password.isNotBlank()) { "faltan UANATACA_USERNAME y UANATACA_PASSWORD" }
        http = WebClient.builder().baseUrl(cfg.baseUrl.trimEnd('/')).codecs { it.defaultCodecs().maxInMemorySize(8 * 1024 * 1024) }.build()
    }

    override val providerId = "uanataca-precompra"
    override fun capabilities() = setOf(ProviderCapability.ISSUE_CERTIFICATE, ProviderCapability.OPERATION_STATUS)

    override suspend fun products(): List<CertificateProduct> = get("/products").toList()
        .filter { it.path("active").asBoolean(false) }
        .mapNotNull { p -> uuid(p.path("uuid").asString(""))?.let { CertificateProduct(it, p.path("code").asString(""), p.path("name").asString("")) } }

    override suspend fun find(reference: UUID): ProviderRecord? =
        records(get("/certificateRequests?uuid={v}", reference)).firstOrNull { it.reference == reference }

    override suspend fun findByHolder(identification: String): List<ProviderRecord> = records(get("/certificateRequests?q={v}", identification))

    override suspend fun balance(): BigDecimal = get("/uanacredits/balance").let {
        if (it.isNumber) it.decimalValue() else throw ProviderNotAvailableException("Uanataca devolvió un saldo ilegible")
    }

    override suspend fun submit(application: CertificateApplication, companyRuc: String?): UUID {
        val fields = body(application, companyRuc)
        val payload: Any = if (cfg.bodyAsArray) listOf(fields) else fields
        val location = authorized { bearer ->
            try {
                http.post().uri("/certificateRequests").headers { it.setBearerAuth(bearer) }.contentType(MediaType.APPLICATION_JSON).bodyValue(payload)
                    .retrieve().toBodilessEntity().timeout(timeout).awaitSingle().headers.getFirst(HttpHeaders.LOCATION)
            } catch (e: WebClientResponseException) {
                val code = e.statusCode.value()
                // 401 lo resuelve authorized(). Otro 4xx es un rechazo; 408 y 5xx no dicen si se creó.
                if (code == 401) throw e
                if (code == 403) { log.error("Uanataca negó el permiso para crear solicitudes (se exige SH_ADMIN o SH_OPERATOR)"); throw ProviderNotAvailableException("Uanataca respondió 403") }
                if (code in 400..499 && code != 408) throw ProviderRejectedException("el proveedor rechazó la solicitud: ${reason(e)}")
                throw ProviderUncertainException("Uanataca respondió $code")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ProviderUncertainException("sin respuesta de Uanataca (${e.javaClass.simpleName})")
            }
        }
        return location?.trimEnd('/')?.substringAfterLast('/')?.let(::uuid) ?: throw ProviderUncertainException("Uanataca no devolvió la referencia de la solicitud")
    }

    /** Nombres y formatos de la sección 3.4.3. Los textos van en mayúsculas, como en sus ejemplos. */
    private fun body(a: CertificateApplication, companyRuc: String?): Map<String, Any> {
        val d = a.data
        val text = linkedMapOf(
            "identificationType" to d.idType.wire(), "identification" to d.identification, "fingerprintCode" to d.fingerprintCode?.upper(),
            "names" to d.names.upper(), "lastName1" to d.lastName1.upper(), "lastName2" to d.lastName2?.upper(),
            "birthDate" to d.birthDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")), "nationality" to d.nationality.upper(), "sex" to d.sex.name,
            "phoneNumber" to d.phone, "email" to d.email, "province" to d.province.upper(), "city" to d.city.upper(), "address" to d.address.upper(),
            "productUuid" to d.productId.toString(),
        )
        d.company?.let { c ->
            text += mapOf("ruc" to companyRuc, "company" to c.name.upper(), "department" to c.department?.upper(), "position" to c.position.upper(), "reason" to c.reason.upper(),
                "identificationTypeManager" to c.managerIdType?.wire(), "identificationManager" to c.managerIdentification,
                "namesManager" to c.managerNames?.upper(), "lastNameManager" to c.managerLastName?.upper())
        }
        val out = LinkedHashMap<String, Any>()
        text.forEach { (k, v) -> if (!v.isNullOrBlank()) out[k] = v }
        a.attachments.forEach {
            val type = requireNotNull(it.type)
            out[it.kind.field] = mapOf("name" to "${it.kind.field}.${EXTENSION[type]}", "type" to type, "base64" to Base64.getEncoder().encodeToString(it.content))
        }
        return out
    }

    private suspend fun get(uri: String, vararg vars: Any): JsonNode = try {
        authorized { bearer ->
            http.get().uri(uri, *vars).headers { it.setBearerAuth(bearer) }.retrieve().bodyToMono(JsonNode::class.java).timeout(timeout).awaitSingle()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ProviderNotAvailableException) {
        throw e
    } catch (e: Exception) {
        throw unavailable(e)
    }

    /** Ante 401 renueva el token y repite una vez: un 401 garantiza que la petición no se procesó. */
    private suspend fun <T> authorized(call: suspend (String) -> T): T {
        val first = bearer()
        return try { call(first) } catch (e: WebClientResponseException.Unauthorized) {
            tokenLock.withLock { if (token?.first == first) token = null }
            try { call(bearer()) } catch (again: WebClientResponseException.Unauthorized) { throw unavailable(again) }
        }
    }

    private suspend fun bearer(): String {
        valid()?.let { return it }
        return tokenLock.withLock {
            valid() ?: try {
                val n = http.post().uri("/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(mapOf("username" to cfg.username, "password" to cfg.password))
                    .retrieve().bodyToMono(JsonNode::class.java).timeout(timeout).awaitSingleOrNull()
                val t = n?.path("access_token")?.asString("").orEmpty()
                if (t.isBlank()) throw ProviderNotAvailableException("Uanataca no devolvió access_token")
                token = t to Instant.now().plusSeconds(n!!.path("expires_in").asLong(300))
                t
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProviderNotAvailableException) {
                throw e
            } catch (e: Exception) {
                throw unavailable(e)
            }
        }
    }

    private fun valid() = token?.takeIf { it.second.isAfter(Instant.now().plusSeconds(30)) }?.first

    /** El mensaje de la excepción original incluye la URL (con la identificación): no se propaga ni se registra. */
    private fun unavailable(e: Exception): ProviderNotAvailableException {
        val cause = (e as? WebClientResponseException)?.statusCode?.value()?.toString() ?: e.javaClass.simpleName
        log.warn("Uanataca no disponible: {}", cause)
        return ProviderNotAvailableException("Uanataca no disponible ($cause)")
    }

    /** El cuerpo de error no está documentado: se usa `message` si es JSON y, si no, el texto corto. */
    private fun reason(e: WebClientResponseException): String {
        val raw = e.responseBodyAsString.trim()
        val msg = runCatching { json.readTree(raw).path("message").asString("") }.getOrDefault(raw.takeUnless { it.startsWith("<") }.orEmpty())
        return msg.ifBlank { "HTTP ${e.statusCode.value()}" }.take(300)
    }

    private fun records(n: JsonNode): List<ProviderRecord> = (if (n.isArray) n.toList() else listOf(n)).mapNotNull { r ->
        val ref = uuid(r.path("uuid").asString("")) ?: return@mapNotNull null
        ProviderRecord(ref, r.path("identification").asString(""), uuid(r.path("productUuid").asString("")),
            runCatching { OffsetDateTime.parse(r.path("requestDate").asString("")).toInstant() }.getOrNull(), r.path("status").asString(""))
    }

    private fun HolderIdType.wire() = if (this == HolderIdType.CEDULA) "CÉDULA" else name
    private fun String.upper() = trim().uppercase(Locale.of("es", "EC"))
    private fun uuid(s: String): UUID? = runCatching { UUID.fromString(s) }.getOrNull()

    private companion object {
        val EXTENSION = mapOf(AttachmentTypes.JPEG to "jpg", AttachmentTypes.PNG to "png", AttachmentTypes.PDF to "pdf", AttachmentTypes.MP4 to "mp4")
    }
}
