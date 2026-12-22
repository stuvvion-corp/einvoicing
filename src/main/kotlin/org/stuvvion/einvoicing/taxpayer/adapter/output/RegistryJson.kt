package org.stuvvion.einvoicing.taxpayer.adapter.output

import org.stuvvion.einvoicing.contact.domain.EcuadorId
import org.stuvvion.einvoicing.taxpayer.domain.Taxpayer
import org.stuvvion.einvoicing.taxpayer.domain.TaxpayerEstablishment
import tools.jackson.databind.JsonNode

/** Traduce el JSON del registro (mismo formato en Taxo y en el catastro público del SRI) al modelo propio. Tolerante a campos ausentes. */
internal object RegistryJson {
    private fun JsonNode.text(name: String): String? = path(name).takeIf { it.isString }?.asString()?.trim()?.takeIf { it.isNotEmpty() }
    private fun yesNo(s: String?): Boolean? = when (s?.trim()?.uppercase()) { "SI", "S", "SÍ", "TRUE" -> true; "NO", "N", "FALSE" -> false; else -> null }

    fun establishments(n: JsonNode?): List<TaxpayerEstablishment> {
        if (n == null || !n.isArray) return emptyList()
        val out = ArrayList<TaxpayerEstablishment>()
        for (e in n) {
            out += TaxpayerEstablishment(
                code = (e.text("numeroEstablecimiento") ?: e.text("codigo") ?: "").padStart(3, '0'),
                tradeName = e.text("nombreFantasiaComercial"),
                address = e.text("direccionCompleta") ?: e.text("direccion"),
                isHeadquarters = e.text("tipoEstablecimiento")?.uppercase()?.startsWith("MAT") == true || e.path("matriz").asString("").uppercase() == "SI",
                active = (e.text("estado") ?: "ABIERTO").uppercase().let { it.startsWith("ABI") || it == "ACTIVO" },
            )
        }
        return out
    }

    fun taxpayer(root: JsonNode, ruc: String, est: List<TaxpayerEstablishment>, source: String): Taxpayer? {
        val name = root.text("razonSocial") ?: return null
        val matrix = est.firstOrNull { it.isHeadquarters } ?: est.firstOrNull()
        return Taxpayer(
            identification = root.text("numeroRuc") ?: ruc, idType = EcuadorId.RUC, legalName = name,
            tradeName = matrix?.tradeName, address = matrix?.address,
            status = root.text("estadoContribuyenteRuc"), activity = root.text("actividadEconomicaPrincipal"),
            taxpayerType = root.text("tipoContribuyente"), regime = root.text("regimen"),
            accountingRequired = yesNo(root.text("obligadoLlevarContabilidad")), withholdingAgent = yesNo(root.text("agenteRetencion")),
            specialTaxpayer = yesNo(root.text("contribuyenteEspecial")),
            startDate = root.path("informacionFechasContribuyente").text("fechaInicioActividades")?.take(10),
            establishments = est, source = source,
        )
    }
}
