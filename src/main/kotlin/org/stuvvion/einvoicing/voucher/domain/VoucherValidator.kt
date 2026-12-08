package org.stuvvion.einvoicing.voucher.domain

import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.provider.ProviderInfo
import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal

/** Validaciones de negocio previas a consumir un secuencial. Catálogos completos de la ficha: PENDIENTE (se validan formato, no pertenencia). */
object VoucherValidator {
    private val SUPPORT_NUMBER = Regex("^[0-9]{3}-[0-9]{3}-[0-9]{9}$")
    private val CODE2 = Regex("^[0-9]{2}$")
    private const val MAX_ADDITIONAL = 15

    fun validate(d: VoucherData) {
        val v = mutableListOf<String>()
        reserved(d.additionalInfo, v)
        when (d) {
            is CreditNoteData -> credit(d, v)
            is DebitNoteData -> debit(d, v)
            is WithholdingData -> withholding(d, v)
            is DispatchGuideData -> guide(d, v)
            is PurchaseSettlementData -> settlement(d, v)
        }
        if (v.isNotEmpty()) throw ValidationException(v)
    }

    private fun reserved(info: Map<String, String>, v: MutableList<String>) {
        if (info.keys.any { it.trim().equals(ProviderInfo.FIELD_NAME, ignoreCase = true) }) v += "additionalInfo: '${ProviderInfo.FIELD_NAME}' es un campo reservado del sistema"
        if (info.size + 1 > MAX_ADDITIONAL) v += "additionalInfo admite hasta ${MAX_ADDITIONAL - 1} campos propios"
        if (info.any { it.key.isBlank() || it.value.isBlank() || it.value.length > 300 }) v += "additionalInfo: nombre/valor vacío o mayor a 300 caracteres"
    }

    private fun lines(lines: List<InvoiceLine>, v: MutableList<String>) {
        if (lines.isEmpty()) v += "lines: se requiere al menos una línea"
        lines.forEachIndexed { i, l ->
            if (l.description.isBlank()) v += "lines[$i].description vacío"
            if (l.quantity.signum() <= 0) v += "lines[$i].quantity debe ser > 0"
            if (l.unitPrice.signum() < 0) v += "lines[$i].unitPrice no puede ser negativo"
            if (l.quantity.scale() > 6 || l.unitPrice.scale() > 6) v += "lines[$i]: máximo 6 decimales"
        }
    }

    private fun person(b: Buyer, v: MutableList<String>, who: String) {
        if (b.name.isBlank()) v += "$who.name vacío"
        if (!b.idType.matches(CODE2)) v += "$who.idType debe ser un código de 2 dígitos"
        when (b.idType) {
            "04" -> if (!b.id.matches(Regex("^[0-9]{13}$"))) v += "$who.id (RUC) debe tener 13 dígitos"
            "05" -> if (!b.id.matches(Regex("^[0-9]{10}$"))) v += "$who.id (cédula) debe tener 10 dígitos"
            else -> if (b.id.isBlank()) v += "$who.id vacío"
        }
    }

    private fun credit(d: CreditNoteData, v: MutableList<String>) {
        person(d.buyer, v, "buyer"); lines(d.lines, v)
        if (!d.support.docCode.matches(CODE2)) v += "support.docCode inválido"
        if (!d.support.number.matches(SUPPORT_NUMBER)) v += "support.number debe tener formato 001-001-000000001"
        if (d.support.issueDate.isAfter(d.issueDate)) v += "la nota no puede ser anterior al documento que modifica"
        if (d.reason.isBlank() || d.reason.length > 300) v += "reason requerido (máx. 300)"
        // Regla SRI (fuente secundaria, ver docs/04): facturas a consumidor final no se corrigen con nota de crédito.
        if (d.support.docCode == "01" && d.buyer.idType == "07") v += "las facturas a consumidor final no se corrigen con nota de crédito"
    }

    private fun debit(d: DebitNoteData, v: MutableList<String>) {
        person(d.buyer, v, "buyer")
        if (d.reasons.isEmpty()) v += "reasons: al menos un motivo"
        if (d.reasons.size > 1) v += "reasons: el XSD 1.0.0 de nota de débito admite un único motivo"
        d.reasons.forEachIndexed { i, r ->
            if (r.reason.isBlank() || r.reason.length > 300) v += "reasons[$i].reason requerido (máx. 300)"
            if (r.amount.signum() <= 0) v += "reasons[$i].amount debe ser > 0"
        }
        if (!d.support.number.matches(SUPPORT_NUMBER)) v += "support.number debe tener formato 001-001-000000001"
        if (d.support.issueDate.isAfter(d.issueDate)) v += "la nota no puede ser anterior al documento que modifica"
        if (d.payments.isEmpty()) v += "payments: se requiere al menos un pago"
        val total = VoucherMath.debitNote(d).total
        if (d.payments.isNotEmpty() && d.payments.fold(BigDecimal.ZERO) { a, p -> a + p.total }.compareTo(total) != 0) v += "la suma de pagos debe igualar el valor total ($total)"
    }

    private fun withholding(d: WithholdingData, v: MutableList<String>) {
        person(Buyer(d.subjectIdType, d.subjectId, d.subjectName), v, "subject")
        if (!d.fiscalPeriod.matches(Regex("^(0[1-9]|1[0-2])/[0-9]{4}$"))) v += "fiscalPeriod debe tener formato MM/yyyy"
        if (d.supports.isEmpty()) v += "supports: al menos un documento sustento"
        d.supports.forEachIndexed { i, s ->
            if (!s.docNumber.matches(Regex("^[0-9]{15}$"))) v += "supports[$i].docNumber debe tener 15 dígitos sin guiones"
            if (s.withholdings.isEmpty()) v += "supports[$i].withholdings: al menos una retención"
            if (s.taxes.isEmpty()) v += "supports[$i].taxes: al menos un impuesto del sustento"
            s.withholdings.forEachIndexed { j, w ->
                if (w.taxCode !in setOf("1", "2", "6")) v += "supports[$i].withholdings[$j].taxCode debe ser 1 (renta), 2 (IVA) o 6 (ISD)"
                if (w.base.signum() <= 0 || w.percent.signum() < 0) v += "supports[$i].withholdings[$j]: base > 0 y porcentaje >= 0"
            }
            if (VoucherMath.netPayable(s).signum() < 0) v += "supports[$i]: lo retenido excede el total del sustento"
        }
    }

    private fun guide(d: DispatchGuideData, v: MutableList<String>) {
        if (d.plate.isBlank() || !d.plate.matches(Regex("^[A-Za-z0-9-]{5,20}$"))) v += "plate requerida (placa del vehículo; Res. NAC-DGERCGC26-00000028)"
        if (d.endDate.isBefore(d.startDate)) v += "endDate no puede ser anterior a startDate"
        if (d.startDate.isBefore(d.issueDate)) v += "startDate no puede ser anterior a la fecha de emisión (la guía se emite antes del traslado)"
        if (d.items.isEmpty()) v += "items: al menos un ítem"
        d.items.forEachIndexed { i, it -> if (it.description.isBlank() || it.quantity.signum() <= 0) v += "items[$i]: descripción y cantidad > 0" }
        if (d.carrierName.isBlank() || d.carrierId.isBlank()) v += "transportista requerido"
        if (!d.carrierIdType.matches(CODE2)) v += "carrierIdType debe ser un código de 2 dígitos"
        if (d.recipientId.isBlank() || d.recipientName.isBlank() || d.recipientAddress.isBlank() || d.transferReason.isBlank()) v += "destinatario y motivo de traslado requeridos"
        d.support?.let { if (!it.number.matches(SUPPORT_NUMBER)) v += "support.number debe tener formato 001-001-000000001" }
    }

    private fun settlement(d: PurchaseSettlementData, v: MutableList<String>) {
        person(d.supplier, v, "supplier"); lines(d.lines, v)
        if (d.payments.isEmpty()) v += "payments: se requiere al menos un pago"
        val total = VoucherMath.settlement(d).grandTotal
        if (d.payments.isNotEmpty() && d.payments.fold(BigDecimal.ZERO) { a, p -> a + p.total }.compareTo(total) != 0) v += "la suma de pagos debe igualar el importe total ($total)"
    }
}
