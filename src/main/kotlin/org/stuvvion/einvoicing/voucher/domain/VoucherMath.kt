package org.stuvvion.einvoicing.voucher.domain

import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.document.domain.service.InvoiceCalculator
import java.math.BigDecimal
import java.math.RoundingMode

data class DebitTotals(val base: BigDecimal, val tax: BigDecimal, val total: BigDecimal, val rate: BigDecimal)
data class WithholdingAmount(val line: WithholdingLine, val value: BigDecimal)

/** Cálculos monetarios de los comprobantes derivados. Toda cifra se recalcula en servidor con HALF_UP a 2 decimales. */
object VoucherMath {
    private fun m2(v: BigDecimal) = v.setScale(2, RoundingMode.HALF_UP)

    /** Líneas → totales con la misma calculadora de factura (sin propina). */
    fun lineTotals(buyer: Buyer, date: java.time.LocalDate, lines: List<InvoiceLine>): InvoiceTotals =
        InvoiceCalculator.calculate(InvoiceData(date, buyer, lines, emptyList()))

    fun creditNote(d: CreditNoteData) = lineTotals(d.buyer, d.issueDate, d.lines)
    fun settlement(d: PurchaseSettlementData) = lineTotals(d.supplier, d.issueDate, d.lines)

    fun debitNote(d: DebitNoteData): DebitTotals {
        val base = m2(d.reasons.fold(BigDecimal.ZERO) { a, r -> a + r.amount })
        val tax = m2(base.multiply(d.vat.percent).divide(BigDecimal(100)))
        return DebitTotals(base, tax, base + tax, d.vat.percent)
    }

    fun withheld(l: WithholdingLine): BigDecimal = m2(l.base.multiply(l.percent).divide(BigDecimal(100)))
    fun withholdingAmounts(s: WithholdingSupport) = s.withholdings.map { WithholdingAmount(it, withheld(it)) }
    fun totalWithheld(s: WithholdingSupport): BigDecimal = withholdingAmounts(s).fold(BigDecimal.ZERO) { a, w -> a + w.value }
    /** Lo que se paga neto al sujeto = total del sustento − retenido. */
    fun netPayable(s: WithholdingSupport): BigDecimal = m2(s.total - totalWithheld(s))
}
