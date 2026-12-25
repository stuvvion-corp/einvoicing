package org.stuvvion.einvoicing.document.adapter.input.web

import org.springframework.web.bind.annotation.ResponseStatus
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import org.stuvvion.einvoicing.document.application.port.input.EmitInvoiceUseCase
import org.stuvvion.einvoicing.document.application.port.input.QueryDocumentUseCase
import org.stuvvion.einvoicing.shared.ForbiddenException
import org.stuvvion.einvoicing.shared.RequestContext
import org.stuvvion.einvoicing.shared.ValidationException
import java.util.UUID

/**
 * El tenant sale SOLO del claim `org_id` del token de Management. Ningún parámetro del cliente lo puede sustituir.
 * Solo se aceptan tokens de organización (usuario del cliente). ERP→Facturación con token de servicio: decisión pendiente (docs/08).
 */
@RestController
@RequestMapping("/api/v1/invoices")
class InvoiceController(
    private val emit: EmitInvoiceUseCase,
    private val query: QueryDocumentUseCase,
    private val rideUseCase: org.stuvvion.einvoicing.document.application.port.input.RenderRideUseCase,
    private val mailer: org.stuvvion.einvoicing.document.application.port.output.DocumentMailer,
) {
    /** Reenvía XML y RIDE de un comprobante autorizado. Sin `to` usa el correo del comprador que va en el comprobante. */
    @PostMapping("/{id}/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    suspend fun email(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody body: ResendEmailRequest) =
        mailer.resend(ctx(jwt, null).organizationId, id, body.to)

    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    suspend fun create(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestHeader("Idempotency-Key") idempotencyKey: String,
        @RequestHeader(value = "X-Correlation-Id", required = false) correlation: String?,
        @Valid @RequestBody body: EmitInvoiceRequest,
    ): ResponseEntity<DocumentResponse> {
        if (idempotencyKey.isBlank() || idempotencyKey.length > 100) throw ValidationException(listOf("Idempotency-Key requerido (máx. 100)"))
        val doc = emit.emit(ctx(jwt, correlation), body.emissionPointId, idempotencyKey, body.toDomain())
        // 202: firmado y encolado; el envío al SRI es asíncrono. Consultar el estado por GET.
        return ResponseEntity.status(HttpStatus.ACCEPTED).header("Location", "/api/v1/invoices/${doc.id}").body(DocumentResponse.from(doc))
    }

    @GetMapping("/{id}")
    suspend fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) =
        DocumentResponse.from(query.get(ctx(jwt, null), id))

    @GetMapping
    suspend fun list(@AuthenticationPrincipal jwt: Jwt, @RequestParam(defaultValue = "20") limit: Int, @RequestParam(required = false) cursor: String?): DocumentPage {
        val (items, next) = query.list(ctx(jwt, null), limit, cursor)
        return DocumentPage(items.map(DocumentResponse::from), next)
    }

    @GetMapping("/{id}/xml", produces = [MediaType.APPLICATION_XML_VALUE])
    suspend fun xml(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestParam(defaultValue = "XML_AUTHORIZED") kind: String): ByteArray =
        query.xml(ctx(jwt, null), id, kind)

    @GetMapping("/{id}/ride", produces = [MediaType.TEXT_HTML_VALUE])
    suspend fun ride(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ByteArray =
        rideUseCase.render(ctx(jwt, null), id)

    @GetMapping("/{id}/ride.pdf", produces = [MediaType.APPLICATION_PDF_VALUE])
    suspend fun ridePdf(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ByteArray =
        rideUseCase.renderPdf(ctx(jwt, null), id)

    private fun ctx(jwt: Jwt, correlation: String?): RequestContext {
        val org = jwt.getClaimAsString("org_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: throw ForbiddenException("el token no pertenece a una organización")
        return RequestContext(org, jwt.subject ?: "unknown", correlation?.take(64))
    }
}
