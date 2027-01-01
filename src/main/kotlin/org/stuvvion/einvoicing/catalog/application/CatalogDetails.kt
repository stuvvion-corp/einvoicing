package org.stuvvion.einvoicing.catalog.application

import java.math.BigDecimal

data class PriceListEntry(val name: String, val price: BigDecimal)

/** Datos comerciales de la ficha que comparten facturación, tienda y ERP. Ninguno es obligatorio. */
data class CatalogDetails(
    val auxiliaryCode: String? = null,
    val barcode: String? = null,
    val slug: String? = null,
    val category: String? = null,
    val subcategory: String? = null,
    val brand: String? = null,
    val businessLine: String? = null,
    val tags: List<String> = emptyList(),
    val unit: String = "UND",
    val purchaseUnit: String? = null,
    /** Unidades base que trae una unidad de compra (una caja de 24: 24). */
    val purchaseFactor: BigDecimal? = null,
    val quantityDecimals: Int = 2,
    val standardCost: BigDecimal? = null,
    val marginPct: BigDecimal? = null,
    val minimumPrice: BigDecimal? = null,
    val allowPriceChange: Boolean = false,
    val allowDiscount: Boolean = true,
    val maxDiscountPct: BigDecimal? = null,
    val priceLists: List<PriceListEntry> = emptyList(),
) {
    /** Recorta los textos y convierte los vacíos en `null`. */
    fun normalized(): CatalogDetails {
        fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() }
        return copy(
            auxiliaryCode = auxiliaryCode.clean(), barcode = barcode.clean(), slug = slug.clean()?.lowercase(),
            category = category.clean(), subcategory = subcategory.clean(), brand = brand.clean(), businessLine = businessLine.clean(),
            tags = tags.mapNotNull { it.clean() }.distinct(), unit = unit.clean()?.uppercase() ?: "UND", purchaseUnit = purchaseUnit.clean()?.uppercase(),
            priceLists = priceLists.map { it.copy(name = it.name.trim()) },
        )
    }

    fun violations(): List<String> {
        val v = mutableListOf<String>()
        if ((auxiliaryCode?.length ?: 0) > 25) v += "el código auxiliar admite hasta 25 caracteres"
        if (barcode != null && !barcode.matches(Regex("[\\x21-\\x7E]{4,48}"))) v += "código de barras inválido (4 a 48 caracteres sin espacios)"
        if (slug != null && (slug.length > 120 || !slug.matches(Regex("[a-z0-9]+(-[a-z0-9]+)*")))) v += "el identificador para la web solo admite letras, números y guiones"
        if (listOf(category, subcategory, brand, businessLine).any { (it?.length ?: 0) > 80 }) v += "categoría, subcategoría, marca y línea admiten hasta 80 caracteres"
        if (tags.size > 20 || tags.any { it.length > 40 }) v += "hasta 20 etiquetas de 40 caracteres"
        if (unit !in UNITS || (purchaseUnit != null && purchaseUnit !in UNITS)) v += "unidad inválida (${UNITS.joinToString()})"
        if (purchaseFactor != null && (purchaseFactor.signum() <= 0 || purchaseFactor > MAX_AMOUNT)) v += "el factor de compra debe ser mayor que cero"
        if (quantityDecimals !in 0..6) v += "los decimales de cantidad van de 0 a 6"
        if (listOfNotNull(standardCost, minimumPrice).plus(priceLists.map { it.price }).any { it.signum() < 0 || it > MAX_AMOUNT }) v += "los precios y costos no pueden ser negativos"
        if (marginPct != null && (marginPct.signum() < 0 || marginPct > BigDecimal(10_000))) v += "margen inválido"
        if (maxDiscountPct != null && (maxDiscountPct.signum() < 0 || maxDiscountPct > BigDecimal(100))) v += "el descuento máximo va de 0 a 100"
        val names = priceLists.map { it.name.lowercase() }
        if (priceLists.size > 10 || names.any { it.isEmpty() || it.length > 40 } || names.distinct().size != names.size) v += "hasta 10 listas de precio, con nombres distintos"
        return v
    }

    companion object {
        val UNITS = listOf("UND", "KG", "GR", "LT", "ML", "MT", "M2", "CAJA", "PAQ", "HORA", "SERV")
        private val MAX_AMOUNT = BigDecimal(100_000_000)
    }
}
