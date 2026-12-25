package org.stuvvion.einvoicing.quote

import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.document.adapter.input.web.EmitInvoiceRequest
import org.stuvvion.einvoicing.shared.Authz

data class CreateQuoteRequest(val validUntil: LocalDate, @field:Valid val invoice: EmitInvoiceRequest)
data class QuoteEmailRequest(@field:Email val to: String? = null)
data class QuoteCreated(val id: UUID, val number: Long)
data class QuoteResponse(val id: UUID, val number: Long, val buyerName: String, val total: BigDecimal, val validUntil: LocalDate, val documentId: UUID?)
data class QuoteInvoiced(val documentId: UUID)

@RestController
@RequestMapping("/api/v1/quotes")
class QuoteController(private val service: QuoteService) {

    @GetMapping
    suspend fun list(@AuthenticationPrincipal jwt: Jwt) = service.list(Authz.actor(jwt).organizationId)
        .map { QuoteResponse(it.id, it.number, it.buyerName, it.total, it.validUntil, it.documentId) }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody body: CreateQuoteRequest): QuoteCreated {
        val a = Authz.actor(jwt)
        val (id, number) = service.create(a.organizationId, a.id, body.validUntil, body.invoice)
        return QuoteCreated(id, number)
    }

    @GetMapping("/{id}/pdf")
    suspend fun pdf(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): ResponseEntity<ByteArray> {
        val (quote, pdf) = service.pdf(Authz.actor(jwt).organizationId, id)
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"proforma-${quote.number}.pdf\"").body(pdf)
    }

    @PostMapping("/{id}/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    suspend fun email(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody body: QuoteEmailRequest) =
        service.email(Authz.actor(jwt).organizationId, id, body.to)

    @PostMapping("/{id}/invoice")
    suspend fun invoice(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) =
        QuoteInvoiced(service.invoice(Authz.actor(jwt).toContext(), id))

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = service.delete(Authz.actor(jwt).organizationId, id)
}
