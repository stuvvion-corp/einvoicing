package org.stuvvion.einvoicing.cl.domain

/** Tipos de DTE del SII. 33/34/56/61/52 emitibles; contra los XSD del SII sigue POR VALIDAR (docs/15). */
enum class DteType(val code: Int, val label: String, val emittable: Boolean) {
    FACTURA(33, "Factura Electrónica", true),
    FACTURA_EXENTA(34, "Factura No Afecta o Exenta Electrónica", true),
    NOTA_DEBITO(56, "Nota de Débito Electrónica", true),
    NOTA_CREDITO(61, "Nota de Crédito Electrónica", true),
    GUIA_DESPACHO(52, "Guía de Despacho Electrónica", true);

    val referencing: Boolean get() = this == NOTA_CREDITO || this == NOTA_DEBITO

    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } }
}
