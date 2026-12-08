package org.stuvvion.einvoicing.document.application.port.output

/** Genera la representación impresa (RIDE) a partir del XML del comprobante. */
interface RideRenderer {
    /** @param xml XML firmado o `<autorizacion>` devuelto por el SRI. Devuelve HTML UTF-8. */
    fun renderHtml(xml: ByteArray): ByteArray
}
