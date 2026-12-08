package org.stuvvion.einvoicing.cl.domain

import java.time.LocalDate

/**
 * Reglas de negocio por tipo de DTE (formato v2.5 del SII, resumidas en docs/15): receptor completo en 33/34/56/61; referencia
 * obligatoria en 56/61 (con CodRef 1–3 y razón); traslado completo en 52. POR VALIDAR contra el XSD y el set de pruebas del SII.
 */
object DteValidator {
    private val REFERENCEABLE = setOf(33, 34, 39, 41, 52, 56, 61)
    private val EXTRA_REF = setOf(801, 802, 803, 804, 805, 806, 807, 808, 809, 810, 811, 812, 813, 814, 815)

    fun validate(d: DteData): List<String> {
        val e = mutableListOf<String>()
        if (!Rut.isValid(d.issuer.rut)) e += "RUT del emisor inválido"
        if (!Rut.isValid(d.receiver.rut)) e += "RUT del receptor inválido"
        if (d.receiver.name.isBlank()) e += "falta la razón social del receptor"
        if (d.lines.isEmpty()) e += "el documento requiere al menos una línea"
        d.lines.forEachIndexed { i, l ->
            if (l.name.isBlank() || l.name.length > 80) e += "línea ${i + 1}: nombre vacío o mayor a 80 caracteres"
            if (l.quantity.signum() <= 0) e += "línea ${i + 1}: cantidad debe ser mayor a 0"
            if (l.unitPrice.signum() < 0) e += "línea ${i + 1}: precio negativo"
        }
        if (d.type in setOf(DteType.FACTURA, DteType.FACTURA_EXENTA, DteType.NOTA_CREDITO, DteType.NOTA_DEBITO)) {
            if (d.receiver.giro.isNullOrBlank()) e += "falta el giro del receptor"
            if (d.receiver.address.isNullOrBlank()) e += "falta la dirección del receptor"
            if (d.receiver.comuna.isNullOrBlank()) e += "falta la comuna del receptor"
        }
        if (d.type.referencing) {
            if (d.references.isEmpty()) e += "${d.type.label}: la zona Referencia es obligatoria"
            if (d.references.none { it.tpoDocRef in REFERENCEABLE }) e += "debe referenciar al menos un DTE (33, 34, 39, 41, 52, 56 o 61)"
        }
        d.references.forEachIndexed { i, r ->
            if (r.tpoDocRef !in REFERENCEABLE && r.tpoDocRef !in EXTRA_REF) e += "referencia ${i + 1}: tipo de documento no reconocido"
            if (r.folioRef.isBlank() || r.folioRef.length > 18) e += "referencia ${i + 1}: folio vacío o mayor a 18 caracteres"
            if (r.fchRef.isAfter(d.issueDate)) e += "referencia ${i + 1}: la fecha no puede ser posterior a la del documento"
            if (d.type.referencing) {
                if (r.codRef == null || r.codRef !in 1..3) e += "referencia ${i + 1}: CodRef debe ser 1 (anula), 2 (corrige texto) o 3 (corrige montos)"
                if (r.razonRef.isNullOrBlank()) e += "referencia ${i + 1}: falta la razón de la referencia"
            }
        }
        if (d.type == DteType.GUIA_DESPACHO) {
            val t = d.transport
            if (t == null) e += "guía de despacho: falta el traslado (IndTraslado)"
            else {
                if (t.indTraslado !in 1..9) e += "IndTraslado debe estar entre 1 y 9"
                if (t.patente.isNullOrBlank()) e += "falta la patente del vehículo"
                if (t.rutChofer.isNullOrBlank() || !Rut.isValid(t.rutChofer)) e += "RUT del chofer inválido o ausente"
                if (t.nombreChofer.isNullOrBlank()) e += "falta el nombre del chofer"
                if (t.dirDest.isNullOrBlank() || t.cmnaDest.isNullOrBlank()) e += "falta la dirección o comuna de destino"
                if (t.rutTransporte != null && !Rut.isValid(t.rutTransporte)) e += "RUT del transportista inválido"
            }
        } else if (d.transport != null) e += "solo la guía de despacho lleva datos de traslado"
        if (d.issueDate.isAfter(LocalDate.now().plusDays(1))) e += "la fecha de emisión no puede ser futura"
        return e
    }
}
