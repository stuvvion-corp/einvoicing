package org.stuvvion.einvoicing.voucher.domain

import org.stuvvion.einvoicing.document.domain.model.*
import java.time.*

data class VoidDecision(val eligible: Boolean, val deadline: LocalDate?, val reason: String, val alternative: String?)

/**
 * Regla de anulación (Res. NAC-DGERCGC25-00000014 reformada por NAC-DGERCGC25-00000017, según fuentes secundarias; ver docs/04):
 * un comprobante autorizado puede anularse hasta el día 7 del mes siguiente a su emisión (si cae en fin de semana/feriado pasa al
 * siguiente día hábil); después solo corresponde nota de crédito. Facturas a consumidor final no se anulan. El SRI no ofrece
 * servicio web de anulación: el trámite se hace en el portal; este sistema solo evalúa elegibilidad y registra la confirmación.
 */
object VoidPolicy {
    private val ZONE = ZoneId.of("America/Guayaquil")
    const val LAST_DAY = 7

    /** [holidays]: feriados nacionales conocidos (configurable). Sin lista solo se consideran fines de semana: POR VALIDAR. */
    fun evaluate(doc: FiscalDocument, now: Instant, holidays: Set<LocalDate> = emptySet()): VoidDecision {
        if (doc.taxStatus == TaxStatus.VOIDED) return VoidDecision(false, null, "ya está anulado", null)
        if (doc.state != DocumentState.AUTHORIZED) return VoidDecision(false, null, "solo se anulan comprobantes autorizados", null)
        if (doc.type == DocumentType.FACTURA && doc.buyerIdType == "07")
            return VoidDecision(false, null, "las facturas a consumidor final no se anulan", null)
        val emitted = (doc.authorizedAt ?: doc.createdAt).atZone(ZONE).toLocalDate()
        val deadline = deadlineFor(emitted, holidays)
        val today = now.atZone(ZONE).toLocalDate()
        return if (!today.isAfter(deadline)) VoidDecision(true, deadline, "dentro del plazo", null)
        else VoidDecision(false, deadline, "venció el plazo de anulación", if (doc.type == DocumentType.FACTURA) "emitir nota de crédito" else null)
    }

    fun deadlineFor(emitted: LocalDate, holidays: Set<LocalDate>): LocalDate {
        var d = emitted.plusMonths(1).withDayOfMonth(LAST_DAY)
        while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY || d in holidays) d = d.plusDays(1)
        return d
    }
}
