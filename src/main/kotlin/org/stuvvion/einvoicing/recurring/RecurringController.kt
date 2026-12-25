package org.stuvvion.einvoicing.recurring

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.document.adapter.input.web.EmitInvoiceRequest
import org.stuvvion.einvoicing.shared.Authz

/** `invoice.issueDate` se ignora: cada emisión lleva la fecha del día en que sale. */
data class CreateRecurringRequest(
    @field:NotBlank @field:Size(max = 120) val name: String,
    val frequency: Frequency,
    val start: LocalDate,
    @field:Valid val invoice: EmitInvoiceRequest,
)
data class ActiveRequest(val active: Boolean)
data class RecurringId(val id: UUID)
data class RecurringResponse(
    val id: UUID, val name: String, val frequency: Frequency, val nextRun: LocalDate, val active: Boolean,
    val lastDocumentId: UUID?, val lastError: String?,
)

@RestController
@RequestMapping("/api/v1/recurring-invoices")
class RecurringController(private val service: RecurringService) {

    @GetMapping
    suspend fun list(@AuthenticationPrincipal jwt: Jwt) = service.list(Authz.actor(jwt).organizationId)
        .map { RecurringResponse(it.id, it.name, it.frequency, it.nextRun, it.active, it.lastDocumentId, it.lastError) }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody body: CreateRecurringRequest): RecurringId {
        val a = Authz.actor(jwt)
        return RecurringId(service.create(a.organizationId, a.id, body.name, body.frequency, body.start, body.invoice))
    }

    @PutMapping("/{id}/active")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun active(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @RequestBody body: ActiveRequest) =
        service.setActive(Authz.actor(jwt).organizationId, id, body.active)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) =
        service.delete(Authz.actor(jwt).organizationId, id)
}
