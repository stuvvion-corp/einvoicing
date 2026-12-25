package org.stuvvion.einvoicing.document.adapter.input.web

import org.stuvvion.einvoicing.document.domain.model.IceTax
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.stuvvion.einvoicing.document.domain.model.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class BuyerRequest(
    @field:Pattern(regexp = "^[0-9]{2}$") val idType: String,
    @field:NotBlank @field:Size(max = 20) val id: String,
    @field:NotBlank @field:Size(max = 300) val name: String,
    @field:Size(max = 300) val address: String? = null,
    @field:Email @field:Size(max = 300) val email: String? = null,
)

data class LineRequest(
    @field:NotBlank @field:Size(max = 25) val mainCode: String,
    @field:NotBlank @field:Size(max = 300) val description: String,
    @field:NotNull val quantity: BigDecimal,
    @field:NotNull val unitPrice: BigDecimal,
    val discount: BigDecimal = BigDecimal.ZERO,
    @field:NotNull val vat: IvaRate,
    @field:Size(max = 25) val auxiliaryCode: String? = null,
    val ice: IceTax? = null,
    val bottles: BigDecimal? = null,
)

data class PaymentRequest(
    @field:Pattern(regexp = "^[0-9]{2}$") val method: String,
    @field:NotNull val total: BigDecimal,
    val term: BigDecimal? = null,
    @field:Size(max = 10) val termUnit: String? = null,
)

data class EmitInvoiceRequest(
    @field:NotNull val emissionPointId: UUID,
    @field:NotNull val issueDate: LocalDate,
    @field:Valid val buyer: BuyerRequest,
    @field:NotEmpty @field:Size(max = 500) val lines: List<@Valid LineRequest>,
    @field:NotEmpty @field:Size(max = 20) val payments: List<@Valid PaymentRequest>,
    @field:Size(max = 15) val additionalInfo: Map<@Size(max = 300) String, @Size(max = 300) String> = emptyMap(),
    val tip: BigDecimal = BigDecimal.ZERO,
    @field:Size(max = 10) val plate: String? = null,
) {
    fun toDomain() = InvoiceData(
        issueDate, Buyer(buyer.idType, buyer.id, buyer.name, buyer.address, buyer.email),
        lines.map { InvoiceLine(it.mainCode, it.description, it.quantity, it.unitPrice, it.discount, it.vat, it.auxiliaryCode?.takeIf(String::isNotBlank), it.ice, it.bottles) },
        payments.map { Payment(it.method, it.total, it.term, it.termUnit) },
        additionalInfo, tip, plate = plate?.takeIf(String::isNotBlank),
    )
}

data class DocumentResponse(
    val id: UUID,
    val accessKey: String,
    val documentType: String,
    val environment: Int,
    val sequential: Int,
    /** Estado técnico del proceso. */
    val state: String,
    /** Estado reconocido por el SRI (distinto del técnico). */
    val taxStatus: String,
    val authorizationNumber: String?,
    val authorizedAt: Instant?,
    val total: BigDecimal,
    val lastError: String?,
    val createdAt: Instant,
) {
    companion object {
        fun from(d: FiscalDocument) = DocumentResponse(
            d.id, d.accessKey.value, d.type.code, d.environment.code, d.sequential, d.state.name, d.taxStatus.name,
            d.authorizationNumber, d.authorizedAt, d.total, d.lastError, d.createdAt,
        )
    }
}

data class ResendEmailRequest(@field:Email @field:Size(max = 254) val to: String? = null)

data class DocumentPage(val items: List<DocumentResponse>, val nextCursor: String?)
