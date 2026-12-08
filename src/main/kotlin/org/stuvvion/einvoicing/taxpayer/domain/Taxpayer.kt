package org.stuvvion.einvoicing.taxpayer.domain

data class TaxpayerEstablishment(val code: String, val tradeName: String?, val address: String?, val isHeadquarters: Boolean, val active: Boolean)

/** Datos públicos de un contribuyente. Email y teléfono NO están en el registro público del SRI: no se inventan. */
data class Taxpayer(
    val identification: String,
    val idType: String,
    val legalName: String,
    val tradeName: String?,
    val address: String?,
    val status: String?,
    val activity: String?,
    val taxpayerType: String?,
    val regime: String?,
    val accountingRequired: Boolean?,
    val withholdingAgent: Boolean?,
    val specialTaxpayer: Boolean?,
    val startDate: String?,
    val establishments: List<TaxpayerEstablishment>,
    val source: String,
)
