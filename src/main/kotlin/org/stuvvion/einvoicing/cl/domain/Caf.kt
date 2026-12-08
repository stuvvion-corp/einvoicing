package org.stuvvion.einvoicing.cl.domain

import java.security.PrivateKey

/** CAF (Código de Autorización de Folios) entregado por el SII. El XML original se conserva íntegro (va dentro del TED). */
class Caf(
    val rutEmisor: String, val tipoDte: Int, val desde: Long, val hasta: Long,
    val fechaAutorizacion: String, val idk: String, val rawCafXml: String, val privateKey: PrivateKey,
) {
    fun covers(folio: Long) = folio in desde..hasta
}
