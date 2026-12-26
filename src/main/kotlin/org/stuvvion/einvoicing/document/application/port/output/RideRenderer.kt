package org.stuvvion.einvoicing.document.application.port.output

import org.stuvvion.einvoicing.issuer.branding.IssuerBranding

/** Genera la representación impresa (RIDE) a partir del XML del comprobante. */
interface RideRenderer {
    /** @param xml XML firmado o `<autorizacion>` devuelto por el SRI. Devuelve HTML UTF-8. */
    fun renderHtml(xml: ByteArray, branding: IssuerBranding? = null): ByteArray

    /** Igual que [renderHtml] pero en PDF (con código de barras de la clave de acceso). */
    fun renderPdf(xml: ByteArray, branding: IssuerBranding? = null): ByteArray

    /** RIDE en PDF de un comprobante que emitió un tercero: no lleva los datos de este proveedor de facturación. */
    fun renderReceivedPdf(xml: ByteArray): ByteArray
}
