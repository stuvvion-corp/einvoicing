package org.stuvvion.einvoicing.certificate.enrollment.adapter

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.core.io.buffer.DataBufferLimitException
import org.springframework.core.io.buffer.DataBufferUtils
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.codec.multipart.Part
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.certificate.CertificateProduct
import org.stuvvion.einvoicing.certificate.enrollment.application.*
import org.stuvvion.einvoicing.shared.Actor
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.ValidationException
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue
import java.time.Instant
import java.util.UUID

data class CertificateRequestResponse(
    val id: UUID, val issuerId: UUID, val productId: UUID, val status: String, val providerReference: UUID?, val detail: String?,
    val createdAt: Instant, val updatedAt: Instant, val nextStep: String,
) {
    companion object {
        fun from(r: CertificateRequest) = CertificateRequestResponse(r.id, r.issuerId, r.productId, r.status.name, r.providerReference, r.detail, r.createdAt, r.updatedAt,
            when (r.status) {
                CertificateRequestStatus.SUBMITTING, CertificateRequestStatus.UNCERTAIN -> "Esperar: se está confirmando el envío con el proveedor. No la envíe de nuevo"
                CertificateRequestStatus.IN_REVIEW -> "Esperar la validación de identidad del proveedor"
                CertificateRequestStatus.ACTION_REQUIRED -> "El proveedor pidió una corrección: siga las indicaciones de su correo"
                CertificateRequestStatus.ISSUED -> "El titular genera su firma con el enlace que Uanataca le envió por correo; después cargue el P12 en el emisor"
                CertificateRequestStatus.REJECTED -> "El proveedor rechazó la solicitud: revise los datos y envíe otra"
                CertificateRequestStatus.CANCELED -> "Solicitud cancelada en el proveedor"
                CertificateRequestStatus.FAILED -> "No se registró en el proveedor: revise los datos y envíe otra con una nueva Idempotency-Key"
            })
    }
}

/** Compra de certificados de firma. Solo OWNER: gasta saldo y envía datos biométricos del titular al proveedor. */
@RestController
@RequestMapping("/api/v1")
class CertificateRequestController(private val service: CertificateRequestService, private val audit: AuditLog, private val json: JsonMapper) {

    @GetMapping("/certificate-products")
    suspend fun products(@AuthenticationPrincipal jwt: Jwt): List<CertificateProduct> = service.products(owner(jwt).toContext())

    @GetMapping("/issuers/{id}/certificate-requests")
    suspend fun list(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): List<CertificateRequestResponse> =
        service.list(owner(jwt).toContext(), id).map { CertificateRequestResponse.from(it) }

    /** Multipart: parte `data` (JSON de ApplicantData) y un archivo por cada campo de AttachmentKind (`frontIdentification`, `selfie`…). */
    @PostMapping("/issuers/{id}/certificate-requests", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.ACCEPTED)
    suspend fun submit(
        @AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestHeader("Idempotency-Key") key: String, @RequestBody parts: MultiValueMap<String, Part>,
    ): CertificateRequestResponse {
        val a = owner(jwt)
        return try {
            val r = service.submit(a.toContext(), id, key, application(parts))
            audit.record(a, "certificate_request.submit", "issuer", id.toString(), Outcome.SUCCESS, "solicitud ${r.id}; titular autorizó el envío de datos")
            CertificateRequestResponse.from(r)
        } catch (e: Exception) {
            audit.record(a, "certificate_request.submit", "issuer", id.toString(), Outcome.FAILURE, e.javaClass.simpleName)
            throw e
        }
    }

    private suspend fun application(parts: MultiValueMap<String, Part>): CertificateApplication {
        val raw = read(parts.getFirst("data") ?: throw ValidationException(listOf("falta la parte 'data'")), 64 * 1024)
        val data = try { json.readValue<ApplicantData>(raw) } catch (e: Exception) { throw ValidationException(listOf("data: JSON inválido o incompleto")) }
        val files = parts.filterKeys { it != "data" }.flatMap { (name, list) ->
            val kind = AttachmentKind.byField(name) ?: throw ValidationException(listOf("archivo no reconocido"))
            list.map { Attachment(kind, read(it, kind.maxBytes)) }
        }
        return CertificateApplication(data, files)
    }

    private suspend fun read(part: Part, max: Int): ByteArray {
        val joined = try { DataBufferUtils.join(part.content(), max).awaitSingle() }
            catch (e: DataBufferLimitException) { throw ValidationException(listOf("${part.name()}: supera ${max / 1024} KB")) }
            catch (e: NoSuchElementException) { throw ValidationException(listOf("${part.name()}: vacío")) }
        try { return ByteArray(joined.readableByteCount()).also { joined.read(it) } } finally { DataBufferUtils.release(joined) }
    }

    private suspend fun owner(jwt: Jwt): Actor {
        val a = Authz.actor(jwt)
        if (!a.isOwner) { audit.record(a, "certificate_request", null, null, Outcome.DENIED); Authz.requireOwner(a) }
        return a
    }
}
