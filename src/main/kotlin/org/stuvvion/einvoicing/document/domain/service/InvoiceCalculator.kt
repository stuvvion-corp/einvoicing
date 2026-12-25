package org.stuvvion.einvoicing.document.domain.service

import org.stuvvion.einvoicing.document.domain.model.*
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Cálculo determinista de totales. Regla de consistencia: el valor del impuesto por grupo es la SUMA de los
 * valores de impuesto por línea (cada uno redondeado a 2 decimales HALF_UP), de modo que líneas y totales
 * nunca difieren (el SRI rechaza "error en diferencias", código 52). El método de redondeo exacto que el SRI
 * tolera es POR VALIDAR contra el ambiente de pruebas.
 */
object InvoiceCalculator {
    private val CENT = 2
    private val HUNDRED = BigDecimal("100")

    private fun money(v: BigDecimal): BigDecimal = v.setScale(CENT, RoundingMode.HALF_UP)

    fun calculate(data: InvoiceData): InvoiceTotals {
        val calculated = data.lines.map { line ->
            val net = money(line.quantity.multiply(line.unitPrice).subtract(line.discount))
            val ice = line.ice?.let { i ->
                if (i.specific) LineTax(ExtraTaxes.ICE_CODE, i.code, i.rate, line.quantity, money(line.quantity.multiply(i.rate)))
                else LineTax(ExtraTaxes.ICE_CODE, i.code, i.rate, net, money(net.multiply(i.rate).divide(HUNDRED)))
            }
            val irbpnr = line.bottles?.let {
                LineTax(ExtraTaxes.IRBPNR_CODE, ExtraTaxes.IRBPNR_PERCENT_CODE, ExtraTaxes.IRBPNR_PER_BOTTLE, it, money(it.multiply(ExtraTaxes.IRBPNR_PER_BOTTLE)))
            }
            val rate = line.vat.percent
            val base = if (ice == null) net else net.add(ice.amount)
            val tax = money(base.multiply(rate).divide(HUNDRED))
            CalculatedLine(line, net, LineTax(IvaRate.IVA_TAX_CODE, line.vat.percentCode, rate, base, tax), listOfNotNull(ice, irbpnr))
        }
        val subtotal = money(calculated.fold(BigDecimal.ZERO) { a, c -> a.add(c.netTotal) })
        val discount = money(data.lines.fold(BigDecimal.ZERO) { a, l -> a.add(l.discount) })
        val groups = calculated.flatMap { it.taxes }.groupBy { it.taxCode to it.percentCode }
            .map { (key, items) ->
                TaxTotal(
                    taxCode = key.first,
                    percentCode = key.second,
                    rate = items.first().rate,
                    base = money(items.fold(BigDecimal.ZERO) { a, t -> a.add(t.base) }),
                    amount = money(items.fold(BigDecimal.ZERO) { a, t -> a.add(t.amount) }),
                )
            }
            .sortedWith(compareBy({ it.taxCode.toInt() }, { it.percentCode.toInt() }))
        val taxSum = groups.fold(BigDecimal.ZERO) { a, g -> a.add(g.amount) }
        val tip = money(data.tip)
        val grand = money(subtotal.add(taxSum).add(tip))
        return InvoiceTotals(calculated, subtotal, discount, groups, tip, grand)
    }
}
