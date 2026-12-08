package org.stuvvion.einvoicing.cl.domain

import java.time.LocalDate

data class ClIssuerData(val rut: String, val legalName: String, val giro: String, val acteco: Int, val address: String, val comuna: String)
data class ClReceiverData(val rut: String, val name: String, val giro: String?, val address: String?, val comuna: String?)
/** Referencia a otro documento (obligatoria en 56/61). CodRef: 1 = anula el documento, 2 = corrige texto, 3 = corrige montos. */
data class DteReference(val tpoDocRef: Int, val folioRef: String, val fchRef: LocalDate, val codRef: Int? = null, val razonRef: String? = null)
/** Traslado (guía 52). IndTraslado: 1 venta, 2 venta por efectuar, 3 consignación, 4 entrega gratuita, 5 traslado interno, 6 otros no venta, 7 guía de devolución, 8 traslado para exportación, 9 venta para exportación. */
data class ClTransport(val indTraslado: Int, val patente: String?, val rutChofer: String?, val nombreChofer: String?, val dirDest: String?, val cmnaDest: String?, val rutTransporte: String? = null)
data class DteData(
    val type: DteType, val folio: Long, val issueDate: LocalDate, val issuer: ClIssuerData, val receiver: ClReceiverData, val lines: List<DteLine>,
    val references: List<DteReference> = emptyList(), val transport: ClTransport? = null,
)
