package org.stuvvion.einvoicing.voucher.domain

import org.stuvvion.einvoicing.document.domain.model.*
import java.math.BigDecimal
import java.time.LocalDate

/** Comprobante sustento (el documento que se modifica o respalda). */
data class SupportDoc(
    /** Tabla de tipos de comprobante (01 factura, 03 liquidación, ...). */
    val docCode: String,
    /** Formato 001-001-000000001 (15 dígitos con guiones). */
    val number: String,
    val issueDate: LocalDate,
)

sealed interface VoucherData {
    val issueDate: LocalDate
    val additionalInfo: Map<String, String>
    val type: DocumentType
}

/** Nota de crédito (04). Los montos se recalculan en el servidor: el cliente no envía totales. */
data class CreditNoteData(
    override val issueDate: LocalDate, val buyer: Buyer, val support: SupportDoc, val reason: String,
    val lines: List<InvoiceLine>, override val additionalInfo: Map<String, String> = emptyMap(), val currency: String = "DOLAR",
) : VoucherData { override val type get() = DocumentType.NOTA_CREDITO }

data class DebitReason(val reason: String, val amount: BigDecimal)

/** Nota de débito (05): motivos con valor y una tarifa de IVA aplicable a la base. */
data class DebitNoteData(
    override val issueDate: LocalDate, val buyer: Buyer, val support: SupportDoc, val reasons: List<DebitReason>,
    val vat: IvaRate, val payments: List<Payment>, override val additionalInfo: Map<String, String> = emptyMap(),
) : VoucherData { override val type get() = DocumentType.NOTA_DEBITO }

data class WithholdingLine(
    /** 1 = Renta, 2 = IVA, 6 = ISD (Tabla de impuestos de la ficha). */
    val taxCode: String,
    /** Código de retención del catálogo del SRI (p. ej. 312). */
    val withholdingCode: String,
    val base: BigDecimal,
    /** Porcentaje a retener (p. ej. 1.75). */
    val percent: BigDecimal,
)

data class SupportTax(val taxCode: String, val percentCode: String, val base: BigDecimal, val rate: BigDecimal, val amount: BigDecimal)

data class WithholdingSupport(
    val supportCode: String,        // codSustento (Tabla 5)
    val docCode: String,            // codDocSustento
    val docNumber: String,          // 15 dígitos sin guiones
    val issueDate: LocalDate,
    val localOrForeign: String = "01",
    val totalWithoutTaxes: BigDecimal,
    val total: BigDecimal,
    val taxes: List<SupportTax>,
    val withholdings: List<WithholdingLine>,
    val paymentMethod: String = "01",
)

/** Comprobante de retención (07) versión 2.0.0. */
data class WithholdingData(
    override val issueDate: LocalDate, val subjectIdType: String, val subjectId: String, val subjectName: String,
    val relatedParty: Boolean = false, val fiscalPeriod: String, val supports: List<WithholdingSupport>,
    override val additionalInfo: Map<String, String> = emptyMap(),
) : VoucherData { override val type get() = DocumentType.COMPROBANTE_RETENCION }

data class DispatchItem(val code: String, val description: String, val quantity: BigDecimal)

/** Guía de remisión (06) v1.1.0, un destinatario. La placa es obligatoria (Res. NAC-DGERCGC26-00000028). */
data class DispatchGuideData(
    override val issueDate: LocalDate, val originAddress: String,
    val carrierName: String, val carrierIdType: String, val carrierId: String,
    val startDate: LocalDate, val endDate: LocalDate, val plate: String,
    val recipientId: String, val recipientName: String, val recipientAddress: String, val transferReason: String,
    val support: SupportDoc?, val items: List<DispatchItem>, override val additionalInfo: Map<String, String> = emptyMap(),
) : VoucherData { override val type get() = DocumentType.GUIA_REMISION }

/** Liquidación de compra (03) v1.1.0: la emite el comprador a un proveedor sin RUC/comprobante. */
data class PurchaseSettlementData(
    override val issueDate: LocalDate, val supplier: Buyer, val lines: List<InvoiceLine>, val payments: List<Payment>,
    override val additionalInfo: Map<String, String> = emptyMap(), val currency: String = "DOLAR",
) : VoucherData { override val type get() = DocumentType.LIQUIDACION_COMPRA }

object VoucherSchemas {
    /** Versiones de XSD empaquetadas y usadas por tipo. Ficha técnica v2.34 vigente. */
    fun versionOf(t: DocumentType) = when (t) {
        DocumentType.FACTURA -> "1.1.0"
        DocumentType.LIQUIDACION_COMPRA -> "1.1.0"
        DocumentType.NOTA_CREDITO -> "1.1.0"
        DocumentType.NOTA_DEBITO -> "1.0.0"
        DocumentType.GUIA_REMISION -> "1.1.0"
        DocumentType.COMPROBANTE_RETENCION -> "2.0.0"
    }
}
