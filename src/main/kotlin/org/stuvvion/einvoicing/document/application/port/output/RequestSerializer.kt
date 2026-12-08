package org.stuvvion.einvoicing.document.application.port.output

import org.stuvvion.einvoicing.document.domain.model.InvoiceData

/** Serialización canónica y estable de la solicitud (para hash de idempotencia y reconstrucción). */
interface RequestSerializer {
    fun toJson(data: InvoiceData): String
    /** Cualquier otra solicitud de comprobante (notas, retención, guía, liquidación). */
    fun toJsonAny(data: Any): String
}
