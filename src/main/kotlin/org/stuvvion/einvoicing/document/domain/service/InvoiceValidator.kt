package org.stuvvion.einvoicing.document.domain.service

import org.stuvvion.einvoicing.document.domain.model.InvoiceData
import org.stuvvion.einvoicing.document.domain.model.InvoiceTotals
import org.stuvvion.einvoicing.provider.ProviderInfo
import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal

/** Validaciones de negocio previas a consumir un secuencial. Los catálogos completos de la ficha son PENDIENTES. */
object InvoiceValidator {
    private const val MAX_ADDITIONAL = 15 // límite defensivo local; confirmar tope oficial en la ficha (POR VALIDAR)
    private val CONSUMER_FINAL_ID = "9999999999999"

    fun validate(data: InvoiceData, totals: InvoiceTotals) {
        val v = mutableListOf<String>()
        if (data.lines.isEmpty()) v += "lines: se requiere al menos una línea"
        data.lines.forEachIndexed { i, l ->
            if (l.description.isBlank()) v += "lines[$i].description vacío"
            if (l.mainCode.isBlank()) v += "lines[$i].mainCode vacío"
            if (l.quantity.signum() <= 0) v += "lines[$i].quantity debe ser > 0"
            if (l.unitPrice.signum() < 0) v += "lines[$i].unitPrice no puede ser negativo"
            if (l.quantity.scale() > 6) v += "lines[$i].quantity admite hasta 6 decimales"
            if (l.unitPrice.scale() > 6) v += "lines[$i].unitPrice admite hasta 6 decimales"
            if (l.discount.signum() < 0) v += "lines[$i].discount no puede ser negativo"
            l.auxiliaryCode?.let { if (it.isBlank() || it.length > 25) v += "lines[$i].auxiliaryCode admite de 1 a 25 caracteres" }
            l.ice?.let {
                if (!it.code.matches(Regex("^3[0-9]{3}$"))) v += "lines[$i].ice.code debe ser un código de la Tabla 18 (3000-3999)"
                if (it.rate.signum() < 0 || it.rate.scale() > 2 || it.rate.precision() - it.rate.scale() > 3) v += "lines[$i].ice.rate fuera de rango (hasta 2 decimales)"
            }
            l.bottles?.let { if (it.signum() <= 0 || it.stripTrailingZeros().scale() > 0) v += "lines[$i].bottles debe ser un entero mayor que 0" }
        }
        totals.lines.forEachIndexed { i, c ->
            if (c.netTotal.signum() < 0) v += "lines[$i]: el descuento excede el valor de la línea"
        }
        val b = data.buyer
        if (b.name.isBlank()) v += "buyer.name vacío"
        if (!b.idType.matches(Regex("^[0-9]{2}$"))) v += "buyer.idType debe ser un código de 2 dígitos"
        when (b.idType) {
            "04" -> if (!b.id.matches(Regex("^[0-9]{13}$"))) v += "buyer.id (RUC) debe tener 13 dígitos"
            "05" -> if (!b.id.matches(Regex("^[0-9]{10}$"))) v += "buyer.id (cédula) debe tener 10 dígitos"
            "07" -> if (b.id != CONSUMER_FINAL_ID) v += "consumidor final: buyer.id debe ser $CONSUMER_FINAL_ID"
            else -> if (b.id.isBlank()) v += "buyer.id vacío"
        }
        if (data.payments.isEmpty()) v += "payments: se requiere al menos un pago"
        data.payments.forEachIndexed { i, p ->
            if (!p.method.matches(Regex("^[0-9]{2}$"))) v += "payments[$i].method debe ser un código de 2 dígitos"
            if (p.total.signum() <= 0) v += "payments[$i].total debe ser > 0"
        }
        val paid = data.payments.fold(BigDecimal.ZERO) { a, p -> a.add(p.total) }
        if (data.payments.isNotEmpty() && paid.compareTo(totals.grandTotal) != 0) {
            v += "la suma de pagos ($paid) debe igualar el importe total (${totals.grandTotal})"
        }
        // Anexo 26: "RUC Proveedor" lo fija el sistema; el cliente no puede enviarlo ni suplantarlo.
        if (data.additionalInfo.keys.any { it.trim().equals(ProviderInfo.FIELD_NAME, ignoreCase = true) })
            v += "additionalInfo: '${ProviderInfo.FIELD_NAME}' es un campo reservado del sistema"
        // El campo del proveedor y el email del comprador (si hay) consumen cupo del máximo local.
        val used = data.additionalInfo.size + (if (data.buyer.email.isNullOrBlank()) 0 else 1) + 1
        if (used > MAX_ADDITIONAL) v += "additionalInfo admite hasta ${MAX_ADDITIONAL - 1 - (if (data.buyer.email.isNullOrBlank()) 0 else 1)} campos propios (el cupo incluye 'RUC Proveedor'${if (data.buyer.email.isNullOrBlank()) "" else " y el email"})"
        if (data.currency.isBlank()) v += "currency vacío"
        data.plate?.let { if (!it.matches(Regex("^[A-Z0-9]{3,10}$"))) v += "plate: letras mayúsculas y números sin espacios ni guiones (3 a 10)" }
        if (v.isNotEmpty()) throw ValidationException(v)
    }
}
