package org.stuvvion.einvoicing.quote

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.adapter.input.web.EmitInvoiceRequest
import org.stuvvion.einvoicing.document.application.port.input.EmitInvoiceUseCase
import org.stuvvion.einvoicing.document.application.port.output.DocumentMailSender
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.application.port.output.IssuerRepository
import org.stuvvion.einvoicing.document.application.port.output.MailAttachment
import org.stuvvion.einvoicing.document.domain.service.InvoiceCalculator
import org.stuvvion.einvoicing.document.domain.service.InvoiceValidator
import org.stuvvion.einvoicing.issuer.branding.IssuerBrandingRepository
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.RequestContext
import org.stuvvion.einvoicing.shared.ValidationException

@Service
class QuoteService(
    private val repo: QuoteRepository,
    private val emit: EmitInvoiceUseCase,
    private val documents: DocumentRepository,
    private val issuers: IssuerRepository,
    private val brandings: IssuerBrandingRepository,
    private val sender: DocumentMailSender,
    private val clock: Clock,
) {
    private val json = tools.jackson.module.kotlin.jacksonObjectMapper()

    private fun today(): LocalDate = LocalDate.now(clock.withZone(ZoneId.of("America/Guayaquil")))

    suspend fun list(org: UUID) = repo.list(org)

    /** Se valida como una factura para que convertirla después no falle. */
    suspend fun create(org: UUID, by: String, validUntil: LocalDate, request: EmitInvoiceRequest): Pair<UUID, Long> {
        if (validUntil.isBefore(today())) throw ValidationException(listOf("la validez no puede ser pasada"))
        issuers.findEmissionPoint(org, request.emissionPointId) ?: throw NotFoundException("punto de emisión no encontrado")
        val dated = request.copy(issueDate = today())
        val data = dated.toDomain()
        val totals = InvoiceCalculator.calculate(data)
        InvoiceValidator.validate(data, totals)
        val id = UUID.randomUUID()
        val number = repo.insert(Quote(id, org, 0, by, data.buyer.name, totals.grandTotal, validUntil, json.writeValueAsString(dated), null))
        return id to number
    }

    suspend fun pdf(org: UUID, id: UUID): Pair<Quote, ByteArray> {
        val quote = find(org, id)
        val request = read(quote)
        val (_, _, issuer) = issuers.findEmissionPoint(org, request.emissionPointId) ?: throw NotFoundException("punto de emisión no encontrado")
        val data = request.toDomain()
        val html = QuotePdf.html(quote.number, issuer, brandings.find(org, issuer.id), data, InvoiceCalculator.calculate(data), quote.validUntil)
        return quote to QuotePdf.pdf(html)
    }

    suspend fun email(org: UUID, id: UUID, to: String?) {
        if (!sender.configured) throw ConflictException("el envío de correo no está configurado en el servidor")
        val (quote, pdf) = pdf(org, id)
        val request = read(quote)
        val recipient = to?.trim()?.takeIf { it.isNotEmpty() } ?: request.toDomain().buyer.email?.takeIf { it.isNotBlank() }
            ?: throw ValidationException(listOf("la proforma no tiene correo del cliente: indique uno"))
        val issuer = issuers.findEmissionPoint(org, request.emissionPointId)!!.third
        val name = issuer.tradeName?.takeIf { it.isNotBlank() } ?: issuer.legalName
        val text = "Adjuntamos la proforma N.º ${quote.number} de $name, válida hasta ${quote.validUntil}."
        val html = "<p>" + text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</p>"
        sender.send(
            recipient, "Proforma ${quote.number} de $name", html, text, listOf(MailAttachment("proforma-${quote.number}.pdf", pdf)),
            "quote-$id-${clock.millis() / 60_000}-${recipient.lowercase().hashCode()}", fromName = name, replyTo = brandings.find(org, issuer.id)?.email,
        )
    }

    /** Emite la factura con fecha de hoy. Repetirlo devuelve la misma factura. */
    suspend fun invoice(ctx: RequestContext, id: UUID): UUID {
        val quote = find(ctx.organizationId, id)
        quote.documentId?.let { return it }
        val key = "quote-$id"
        val document = documents.findByIdempotencyKey(ctx.organizationId, key)?.first ?: run {
            val request = read(quote).copy(issueDate = today())
            emit.emit(ctx, request.emissionPointId, key, request.toDomain())
        }
        repo.invoiced(ctx.organizationId, id, document.id)
        return document.id
    }

    suspend fun delete(org: UUID, id: UUID) {
        if (!repo.delete(org, id)) throw NotFoundException("proforma no encontrada o ya facturada")
    }

    private suspend fun find(org: UUID, id: UUID) = repo.find(org, id) ?: throw NotFoundException("proforma no encontrada")
    private fun read(q: Quote) = json.readValue(q.payload, EmitInvoiceRequest::class.java)
}
