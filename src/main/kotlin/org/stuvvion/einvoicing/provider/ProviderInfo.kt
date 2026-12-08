package org.stuvvion.einvoicing.provider

/**
 * Datos del proveedor del sistema de facturación (STUVVION), exigidos por la normativa SRI:
 * Ficha Técnica v2.34, Anexo 26 — en `infoAdicional` debe constar un `campoAdicional` con nombre
 * exacto "RUC Proveedor" y el RUC del proveedor (alfanumérico, máx. 300 caracteres).
 * Se muestra además en el RIDE y en las respuestas de la API (docs/16_PROVEEDOR_Y_RIDE.md).
 */
data class ProviderInfo(
    val ruc: String,
    val legalName: String,
    val tradeName: String? = null,
    val address: String? = null,
    val email: String? = null,
    val phone: String? = null,
    val softwareName: String = "STUVVION Facturación Electrónica",
) {
    init {
        require(ruc.matches(Regex("^[0-9]{13}$"))) { "PROVIDER_RUC debe tener 13 dígitos" }
        require(legalName.isNotBlank()) { "PROVIDER_LEGAL_NAME vacío" }
    }

    companion object {
        /** Nombre exacto del campo, sensible a mayúsculas (Anexo 26). No es configurable. */
        const val FIELD_NAME = "RUC Proveedor"
    }
}
