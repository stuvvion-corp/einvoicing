package org.stuvvion.einvoicing.document.domain.model

/** Códigos de la Tabla 3 de la ficha técnica del SRI (v2.32 verificada). */
enum class DocumentType(val code: String) {
    FACTURA("01"),
    LIQUIDACION_COMPRA("03"),
    NOTA_CREDITO("04"),
    NOTA_DEBITO("05"),
    GUIA_REMISION("06"),
    COMPROBANTE_RETENCION("07");

    companion object {
        fun fromCode(code: String): DocumentType =
            entries.firstOrNull { it.code == code } ?: throw IllegalArgumentException("tipo de comprobante desconocido: $code")
    }
}

/** Tabla 4: 1 = pruebas, 2 = producción. */
enum class SriEnvironment(val code: Int) {
    TEST(1),
    PRODUCTION(2);

    companion object {
        fun fromCode(code: Int): SriEnvironment =
            entries.firstOrNull { it.code == code } ?: throw IllegalArgumentException("ambiente desconocido: $code")
    }
}
