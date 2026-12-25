package org.stuvvion.einvoicing.document.domain.model

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Tarifas de IVA según la Tabla 17 de la ficha técnica v2.32: (codigoPorcentaje -> tarifa).
 * El impuesto IVA usa `codigo` = 2; el ICE `3` (Tabla 18, forma parte de la base del IVA) y el IRBPNR `5`.
 */
enum class IvaRate(val percentCode: String, val percent: BigDecimal) {
    ZERO("0", BigDecimal("0")),
    FIVE("5", BigDecimal("5")),
    TWELVE("2", BigDecimal("12")),
    THIRTEEN("10", BigDecimal("13")),
    FOURTEEN("3", BigDecimal("14")),
    FIFTEEN("4", BigDecimal("15")),
    NOT_SUBJECT("6", BigDecimal("0")),
    EXEMPT("7", BigDecimal("0"));
    // Tarifa diferenciada 8 % (código 8, sector turístico) existe en la tabla; se añade cuando se confirme su uso con el cliente.

    companion object {
        const val IVA_TAX_CODE = "2"
    }
}

data class Buyer(
    /** Tabla de tipos de identificación de la ficha (p. ej. 04 RUC, 05 cédula, 06 pasaporte, 07 consumidor final, 08 exterior). Catálogo completo: POR VALIDAR. */
    val idType: String,
    val id: String,
    val name: String,
    val address: String? = null,
    val email: String? = null,
)

data class InvoiceLine(
    val mainCode: String,
    val description: String,
    val quantity: BigDecimal,
    val unitPrice: BigDecimal,
    val discount: BigDecimal = BigDecimal.ZERO,
    val vat: IvaRate,
    /** `codigoAuxiliar`; obligatorio en transporte comercial (Anexo 25: H492001 / H492002). */
    val auxiliaryCode: String? = null,
    val ice: IceTax? = null,
    /** Número de botellas plásticas no retornables gravadas con IRBPNR. */
    val bottles: BigDecimal? = null,
)

/**
 * ICE de una línea. El código y la tarifa los indica quien emite (cambian cada año por resolución).
 * Ad valórem: [rate] es porcentaje sobre el valor neto. Específico: [rate] es el valor por unidad.
 */
data class IceTax(val code: String, val rate: BigDecimal, val specific: Boolean = false)

object ExtraTaxes {
    const val ICE_CODE = "3"
    const val IRBPNR_CODE = "5"
    const val IRBPNR_PERCENT_CODE = "5001"
    val IRBPNR_PER_BOTTLE = BigDecimal("0.02")
}

data class Payment(
    /** Código de forma de pago (Tabla de la ficha). Catálogo completo: POR VALIDAR. */
    val method: String,
    val total: BigDecimal,
    val term: BigDecimal? = null,
    val termUnit: String? = null,
)

/** Solicitud comercial de factura (entrada del caso de uso). No contiene datos del emisor: esos salen de la configuración fiscal. */
data class InvoiceData(
    val issueDate: LocalDate,
    val buyer: Buyer,
    val lines: List<InvoiceLine>,
    val payments: List<Payment>,
    val additionalInfo: Map<String, String> = emptyMap(),
    val tip: BigDecimal = BigDecimal.ZERO,
    val currency: String = "DOLAR",
    /** Placa del vehículo (Anexo 25, operadoras de transporte comercial). */
    val plate: String? = null,
)

data class TaxTotal(val taxCode: String, val percentCode: String, val rate: BigDecimal, val base: BigDecimal, val amount: BigDecimal)

data class LineTax(val taxCode: String, val percentCode: String, val rate: BigDecimal, val base: BigDecimal, val amount: BigDecimal)

data class CalculatedLine(val line: InvoiceLine, val netTotal: BigDecimal, val tax: LineTax, val extraTaxes: List<LineTax> = emptyList()) {
    /** En el orden en que van al XML: IVA, ICE, IRBPNR. */
    val taxes: List<LineTax> get() = listOf(tax) + extraTaxes
}

data class InvoiceTotals(
    val lines: List<CalculatedLine>,
    val subtotalWithoutTaxes: BigDecimal,
    val totalDiscount: BigDecimal,
    val taxTotals: List<TaxTotal>,
    val tip: BigDecimal,
    val grandTotal: BigDecimal,
)
