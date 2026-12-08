package org.stuvvion.einvoicing.cl.domain

import java.math.BigDecimal
import java.math.RoundingMode

data class DteLine(val name: String, val quantity: BigDecimal, val unitPrice: BigDecimal, val exempt: Boolean = false)
data class DteTotals(val net: Long, val exempt: Long, val vatRate: BigDecimal, val vat: Long, val total: Long, val lineAmounts: List<Long>)

/** CLP no tiene decimales: cada línea se redondea a entero (HALF_UP) y los totales son sumas de enteros. IVA 19%. */
object DteCalculator {
    val VAT_RATE: BigDecimal = BigDecimal("19")

    fun calculate(type: DteType, lines: List<DteLine>): DteTotals {
        require(lines.isNotEmpty()) { "el DTE requiere al menos una línea" }
        val amounts = lines.map { it.quantity.multiply(it.unitPrice).setScale(0, RoundingMode.HALF_UP).toLong() }
        var net = 0L; var exempt = 0L
        lines.forEachIndexed { i, l -> if (l.exempt || type == DteType.FACTURA_EXENTA) exempt += amounts[i] else net += amounts[i] }
        val vat = BigDecimal(net).multiply(VAT_RATE).divide(BigDecimal(100), 0, RoundingMode.HALF_UP).toLong()
        return DteTotals(net, exempt, VAT_RATE, vat, net + exempt + vat, amounts)
    }
}
