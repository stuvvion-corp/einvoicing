package org.stuvvion.einvoicing.issuer.adapter.input.web

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.codec.multipart.FilePart
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.springframework.http.codec.multipart.FormFieldPart
import org.springframework.util.MultiValueMap
import org.springframework.http.codec.multipart.Part
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.issuer.application.*
import org.stuvvion.einvoicing.shared.*
import org.stuvvion.einvoicing.shared.crypto.Pkcs12Support
import org.springframework.core.io.buffer.DataBufferUtils
import java.time.Instant
import java.util.UUID

data class CreateIssuerRequest(
    @field:Pattern(regexp = "^(EC|CL)$") val jurisdiction: String = "EC",
    @field:NotBlank @field:Size(max = 13) val taxId: String,
    @field:NotBlank @field:Size(max = 300) val legalName: String,
    @field:Size(max = 300) val tradeName: String? = null,
    @field:NotBlank @field:Size(max = 300) val matrixAddress: String,
    val accountingRequired: Boolean = false,
    @field:Size(max = 13) val specialTaxpayer: String? = null,
    @field:Size(max = 8) val withholdingAgent: String? = null,
    @field:Size(max = 300) val rimpeLegend: String? = null,
    @field:Min(1) @field:Max(2) val environment: Int = 1,
    @field:Size(max = 80) val clGiro: String? = null,
    val clActeco: Int? = null,
    @field:Size(max = 20) val clComuna: String? = null,
)
data class IssuerEnvironmentRequest(@field:Min(1) @field:Max(2) val environment: Int)
data class CreateEstablishmentRequest(@field:Pattern(regexp = "^[0-9]{3}$") val code: String, @field:NotBlank @field:Size(max = 300) val address: String)
/** Sin `code` se asigna el siguiente del establecimiento. */
data class CreateEmissionPointRequest(@field:Pattern(regexp = "^[0-9]{3}$") val code: String? = null)
data class SequencesRequest(val last: Map<String, Long>)
data class IdResponse(val id: UUID)
data class CertificateStatusResponse(
    val subject: String, val serialHex: String, val notBefore: Instant, val notAfter: Instant,
    val keyAlgorithm: String, val fingerprintSha256: String, val daysToExpiry: Long, val expiringSoon: Boolean,
)

/**
 * Alta de emisores, establecimientos, puntos y certificado. Los endpoints exigen token de Management con `org_id`.
 * PENDIENTE: exigir rol/scope de administrador del tenant (`role`/`tenant:*`) cuando Management los fije para stuvfact.
 */
@RestController
@RequestMapping("/api/v1/issuers")
class IssuerController(private val svc: IssuerAdminService, private val audit: AuditLog) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody b: CreateIssuerRequest): IdResponse {
        val a = admin(jwt, "issuer.create")
        val id = audited(a, "issuer.create", "issuer", null) {
            svc.createIssuer(a.toContext(), NewIssuer(b.jurisdiction, b.taxId, b.legalName, b.tradeName, b.matrixAddress, b.accountingRequired,
                b.specialTaxpayer, b.withholdingAgent, b.rimpeLegend, b.environment, b.clGiro, b.clActeco, b.clComuna))
        }
        return IdResponse(id)
    }

    /** Pasa el emisor de pruebas (1) a producción (2) o de vuelta. Solo OWNER. Los comprobantes ya emitidos conservan su ambiente. */
    @PutMapping("/{id}/environment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun environment(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody b: IssuerEnvironmentRequest) {
        val a = admin(jwt, "issuer.environment")
        audited(a, "issuer.environment", "issuer", id.toString()) { svc.changeEnvironment(a.toContext(), id, b.environment) }
    }

    @PostMapping("/{id}/establishments")
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun establishment(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody b: CreateEstablishmentRequest): IdResponse {
        val a = admin(jwt, "establishment.create")
        return IdResponse(audited(a, "establishment.create", "issuer", id.toString()) { svc.createEstablishment(a.toContext(), id, b.code, b.address) })
    }

    @PostMapping("/{id}/establishments/{eid}/emission-points")
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun point(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @PathVariable eid: UUID, @Valid @RequestBody b: CreateEmissionPointRequest): IdResponse {
        val a = admin(jwt, "emission_point.create")
        return IdResponse(audited(a, "emission_point.create", "establishment", eid.toString()) { svc.createEmissionPoint(a.toContext(), id, eid, b.code) })
    }

    @GetMapping("/{id}/emission-points/{pid}/sequences")
    suspend fun sequences(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @PathVariable pid: UUID) =
        SequencesRequest(svc.sequences(Authz.actor(jwt).toContext(), id, pid))

    /** Último número ya emitido con otro sistema, por tipo de comprobante (producción). Solo sube. */
    @PutMapping("/{id}/emission-points/{pid}/sequences")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun raiseSequences(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @PathVariable pid: UUID, @RequestBody b: SequencesRequest) {
        val a = admin(jwt, "emission_point.sequences")
        audited(a, "emission_point.sequences", "emission_point", pid.toString()) { svc.raiseSequences(a.toContext(), id, pid, b.last) }
    }

    /**
     * Carga ÚNICA del certificado (multipart: parte `p12` = archivo, parte `password` = campo de texto). Solo OWNER.
     * La contraseña se valida aquí, se sella con el P12 y NO se vuelve a pedir al emitir comprobantes. Se audita sin registrar secretos.
     */
    @PutMapping("/{id}/certificate", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    suspend fun upload(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestBody parts: MultiValueMap<String, Part>): CertificateStatusResponse {
        val a = admin(jwt, "certificate.upload")
        val file = parts.getFirst("p12") as? FilePart ?: throw ValidationException(listOf("falta la parte 'p12' (archivo)"))
        val pass = (parts.getFirst("password") as? FormFieldPart)?.value() ?: throw ValidationException(listOf("falta el campo 'password'"))
        val bytes = readLimited(file)
        val st = audited(a, "certificate.upload", "issuer", id.toString()) { svc.uploadCertificate(a.toContext(), id, bytes, pass.toCharArray()) }
        return st.toResponse()
    }

    /** Lectura del estado/vencimiento: cualquier miembro de la organización. */
    @GetMapping("/{id}/certificate")
    suspend fun certificate(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) =
        svc.certificateStatus(Authz.actor(jwt).toContext(), id).toResponse()

    private suspend fun admin(jwt: Jwt, action: String): Actor {
        val a = Authz.actor(jwt)
        if (!a.isOwner) {
            audit.record(a, action, null, null, Outcome.DENIED, "rol=${a.role ?: "ninguno"}")
            Authz.requireOwner(a)
        }
        return a
    }

    private suspend fun <T> audited(a: Actor, action: String, targetType: String, targetId: String?, block: suspend () -> T): T = try {
        block().also { audit.record(a, action, targetType, targetId, Outcome.SUCCESS) }
    } catch (e: Exception) {
        audit.record(a, action, targetType, targetId, Outcome.FAILURE, e.javaClass.simpleName)
        throw e
    }

    private suspend fun readLimited(file: FilePart): ByteArray {
        val joined = DataBufferUtils.join(file.content(), Pkcs12Support.MAX_BYTES).awaitSingle()
        try { return ByteArray(joined.readableByteCount()).also { joined.read(it) } } finally { DataBufferUtils.release(joined) }
    }

    private fun CertificateStatus.toResponse() = CertificateStatusResponse(
        metadata.subject, metadata.serialHex, metadata.notBefore, metadata.notAfter, metadata.keyAlgorithm, metadata.fingerprintSha256, daysToExpiry, expiringSoon,
    )
}
