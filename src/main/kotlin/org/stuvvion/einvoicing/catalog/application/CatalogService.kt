package org.stuvvion.einvoicing.catalog.application

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.issuer.branding.IssuerBranding
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.Spreadsheet
import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal
import java.util.UUID

data class CatalogItem(
    val id: UUID, val code: String, val name: String, val kind: String, val unitPrice: BigDecimal, val vatRate: String, val active: Boolean,
    val description: String? = null, val hasImage: Boolean = false, val updatedAt: java.time.Instant? = null,
    val details: CatalogDetails = CatalogDetails(),
)
/** [description], [image] y [details]: `null` conserva lo guardado (clientes que no envían el campo); vacío lo quita. */
data class CatalogInput(
    val code: String, val name: String, val kind: String = "PRODUCT", val unitPrice: BigDecimal = BigDecimal.ZERO, val vatRate: String = "FIFTEEN",
    val description: String? = null, val image: ByteArray? = null, val imageType: String? = null,
    val details: CatalogDetails? = null,
)
class CatalogImage(val bytes: ByteArray, val type: String)
enum class CatalogStatus { ACTIVE, ARCHIVED, ALL }
/**
 * Prefijo de los códigos automáticos: la primera letra y las siguientes consonantes del nombre de la empresa
 * («stuvvion» → STV, «ZXHUB S.A.S.» → ZXH). Sin nombre útil: ITM.
 */
fun catalogPrefix(companyName: String?): String {
    val letters = java.text.Normalizer.normalize(companyName.orEmpty(), java.text.Normalizer.Form.NFD)
        .uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
    if (letters.length < 3) return "ITM"
    val consonants = letters.first() + letters.drop(1).filterNot { it in "AEIOU" }
    return (if (consonants.length >= 3) consonants else letters).take(3)
}

/** Cabecera y fila de ejemplo de la plantilla de carga, en el orden que lee [CatalogService.importRows]. */
val TEMPLATE_HEADER = listOf(
    "codigo (opcional)", "nombre", "tipo (PRODUCTO o SERVICIO)", "precio sin IVA", "iva (15, 5, 0, exento, no objeto)",
    "codigo auxiliar", "codigo de barras", "marca", "descripcion", "categoria", "subcategoria", "linea de negocio", "etiquetas (separadas por coma)",
    "unidad (${CatalogDetails.UNITS.joinToString()})", "unidad de compra", "factor de compra", "decimales de cantidad (0 a 6)",
    "costo", "precio minimo", "permite descuento (SI o NO)", "descuento maximo %", "permite cambiar precio (SI o NO)",
)
val TEMPLATE_EXAMPLE = listOf(
    "", "Ejemplo: Agua mineral 600 ml", "PRODUCTO", "0.50", "15", "PROV-001", "7861234567890", "Marca", "Botella sin gas", "Bebidas", "Aguas", "",
    "agua, bebida", "UND", "CAJA", "24", "0", "0.30", "0.45", "SI", "10", "NO",
)

data class CatalogPage(val items: List<CatalogItem>, val total: Long)
data class CatalogImportResult(val created: Int, val updated: Int, val errors: List<String>)

interface CatalogRepository {
    suspend fun search(org: UUID, q: String?, status: CatalogStatus, limit: Int, offset: Int): CatalogPage
    /** Incluye los archivados. */
    suspend fun find(org: UUID, id: UUID): CatalogItem?
    suspend fun image(org: UUID, id: UUID): CatalogImage?
    /** Mayor número usado en códigos `PREFIJO-n`, incluidos los ítems archivados; 0 si no hay ninguno. */
    suspend fun lastCodeNumber(org: UUID, prefix: String): Int
    /** Ítem con ese código (aunque esté archivado) o, sin código, activo con ese nombre. */
    suspend fun findIdByCode(org: UUID, code: String): UUID?
    suspend fun findIdByName(org: UUID, name: String): UUID?
    suspend fun existsCode(org: UUID, code: String, exceptId: UUID?): Boolean
    suspend fun insert(org: UUID, i: CatalogInput): UUID
    suspend fun update(org: UUID, id: UUID, i: CatalogInput): Boolean
    /** Archiva (`active=false`) o restaura. Devuelve false si el ítem no existe o ya estaba así. */
    suspend fun setActive(org: UUID, id: UUID, active: Boolean): Boolean
}

@Service
class CatalogService(private val repo: CatalogRepository) {
    /** Nombres válidos del enum de tarifas de IVA del dominio; se compara por texto para no acoplar el catálogo al modelo de comprobantes. */
    private val rates = setOf("ZERO", "FIVE", "TWELVE", "FOURTEEN", "FIFTEEN", "NOT_SUBJECT", "EXEMPT", "THIRTEEN")

    suspend fun search(org: UUID, q: String?, limit: Int, offset: Int, status: CatalogStatus = CatalogStatus.ACTIVE) =
        repo.search(org, q?.trim()?.takeIf { it.isNotEmpty() }, status, limit.coerceIn(1, 100), offset.coerceAtLeast(0))

    suspend fun get(org: UUID, id: UUID) = repo.find(org, id) ?: throw NotFoundException("producto no encontrado")

    suspend fun image(org: UUID, id: UUID) = repo.image(org, id) ?: throw NotFoundException("el producto no tiene imagen")

    /** Sin código, se asigna el siguiente `PREFIJO-0001` de la empresa. */
    suspend fun create(org: UUID, i: CatalogInput, companyName: String? = null): UUID {
        val code = i.code.trim().ifEmpty {
            val prefix = catalogPrefix(companyName)
            "$prefix-" + (repo.lastCodeNumber(org, prefix) + 1).toString().padStart(4, '0')
        }
        val n = check(i.copy(code = code))
        if (repo.existsCode(org, n.code, null)) throw ConflictException("ya existe un producto con ese código")
        return repo.insert(org, n)
    }

    suspend fun update(org: UUID, id: UUID, i: CatalogInput) {
        val n = check(i)
        if (repo.existsCode(org, n.code, id)) throw ConflictException("ya existe un producto con ese código")
        if (!repo.update(org, id, n)) throw NotFoundException("producto no encontrado")
    }

    /** Los ítems no se borran: se archivan, y dejan de ofrecerse al facturar. */
    suspend fun delete(org: UUID, id: UUID) { if (!repo.setActive(org, id, false)) throw NotFoundException("producto no encontrado") }

    suspend fun restore(org: UUID, id: UUID) { if (!repo.setActive(org, id, true)) throw NotFoundException("producto archivado no encontrado") }

    /**
     * Carga masiva: las cinco primeras columnas son `codigo,nombre,tipo,precio,iva`; el resto ([TEMPLATE_HEADER]) es opcional.
     * Actualiza por código (o por nombre si no hay código) y crea el resto. Una celda opcional vacía conserva lo guardado.
     */
    suspend fun importRows(org: UUID, rows: List<List<String>>, companyName: String?): CatalogImportResult {
        var created = 0; var updated = 0; val errors = mutableListOf<String>()
        rows.drop(1).take(Spreadsheet.MAX_ROWS).forEachIndexed { i, f ->
            val cell = { n: Int -> f.getOrNull(n)?.trim().orEmpty() }
            try {
                val input = CatalogInput(
                    code = cell(0), name = cell(1), kind = if (cell(2).uppercase().startsWith("S")) "SERVICE" else "PRODUCT",
                    unitPrice = price(cell(3)), vatRate = vatRate(cell(4)), description = cell(8).ifEmpty { null },
                )
                val existing = if (input.code.isNotEmpty()) repo.findIdByCode(org, input.code) else repo.findIdByName(org, input.name)
                if (existing == null) { create(org, input.copy(details = rowDetails(cell, CatalogDetails())), companyName); created++ }
                else {
                    val current = get(org, existing)
                    update(org, existing, input.copy(code = input.code.ifEmpty { current.code }, details = rowDetails(cell, current.details)))
                    repo.setActive(org, existing, true) // volver a cargar un ítem archivado lo restaura
                    updated++
                }
            } catch (e: ValidationException) {
                errors += "línea ${i + 2}: ${e.violations.joinToString("; ")}"
            } catch (e: ConflictException) {
                errors += "línea ${i + 2}: ${e.message}"
            }
        }
        if (rows.size - 1 > Spreadsheet.MAX_ROWS) errors += "se procesaron solo las primeras ${Spreadsheet.MAX_ROWS} filas"
        return CatalogImportResult(created, updated, errors)
    }

    private fun rowDetails(cell: (Int) -> String, base: CatalogDetails): CatalogDetails {
        fun text(n: Int, current: String?) = cell(n).ifEmpty { current }
        fun amount(n: Int, current: BigDecimal?) = if (cell(n).isEmpty()) current else price(cell(n))
        fun flag(n: Int, current: Boolean) = when (cell(n).lowercase()) {
            "" -> current
            "si", "sí", "s" -> true
            "no", "n" -> false
            else -> throw ValidationException(listOf("escriba SI o NO: ${cell(n)}"))
        }
        return base.copy(
            auxiliaryCode = text(5, base.auxiliaryCode), barcode = text(6, base.barcode), brand = text(7, base.brand),
            category = text(9, base.category), subcategory = text(10, base.subcategory), businessLine = text(11, base.businessLine),
            tags = if (cell(12).isEmpty()) base.tags else cell(12).split(',', ';', '|'),
            unit = text(13, base.unit)!!, purchaseUnit = text(14, base.purchaseUnit), purchaseFactor = amount(15, base.purchaseFactor),
            quantityDecimals = if (cell(16).isEmpty()) base.quantityDecimals else cell(16).toIntOrNull() ?: throw ValidationException(listOf("decimales inválidos: ${cell(16)}")),
            standardCost = amount(17, base.standardCost), minimumPrice = amount(18, base.minimumPrice),
            allowDiscount = flag(19, base.allowDiscount), maxDiscountPct = amount(20, base.maxDiscountPct),
            allowPriceChange = flag(21, base.allowPriceChange),
        )
    }

    private fun price(raw: String): BigDecimal {
        if (raw.isEmpty()) return BigDecimal.ZERO
        val text = raw.removePrefix("$").trim().let { if (',' in it && '.' !in it) it.replace(',', '.') else it.replace(",", "") }
        val value = text.toBigDecimalOrNull() ?: throw ValidationException(listOf("precio inválido: $raw"))
        if (value.abs() >= BigDecimal(100_000_000)) throw ValidationException(listOf("precio demasiado grande: $raw"))
        return value.setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros()
    }

    /** Acepta `15`, `15%`, `0.15` (celda de porcentaje de Excel), `exento` y `no objeto`; vacío es 15 %. */
    private fun vatRate(raw: String): String {
        val text = raw.lowercase().removeSuffix("%").trim().replace(',', '.')
        if (text.isEmpty()) return "FIFTEEN"
        if (text.startsWith("exent")) return "EXEMPT"
        if (text.startsWith("no")) return "NOT_SUBJECT"
        val n = text.toBigDecimalOrNull()?.let { if (it.signum() > 0 && it < BigDecimal.ONE) it.movePointRight(2) else it }
        return when (n?.stripTrailingZeros()?.toPlainString()) {
            "0" -> "ZERO"; "5" -> "FIVE"; "12" -> "TWELVE"; "13" -> "THIRTEEN"; "14" -> "FOURTEEN"; "15" -> "FIFTEEN"
            else -> throw ValidationException(listOf("IVA inválido: $raw"))
        }
    }

    private fun check(i: CatalogInput): CatalogInput {
        val v = mutableListOf<String>()
        val image = i.image
        val imageType = image?.takeIf { it.isNotEmpty() }?.let { IssuerBranding.logoType(it, "la imagen") }
        val n = i.copy(code = i.code.trim(), name = i.name.trim(), description = i.description?.trim(), imageType = imageType, details = i.details?.normalized())
        n.details?.let { v += it.violations() }
        if (n.code.isEmpty() || n.code.length > 25) v += "código obligatorio (máx. 25)"
        if (n.name.isEmpty() || n.name.length > 300) v += "nombre obligatorio (máx. 300)"
        if ((n.description?.length ?: 0) > 2000) v += "la descripción admite hasta 2000 caracteres"
        if (n.kind !in setOf("PRODUCT", "SERVICE")) v += "tipo inválido"
        if (n.unitPrice.signum() < 0) v += "el precio no puede ser negativo"
        if (n.vatRate !in rates) v += "tarifa de IVA inválida"
        if (v.isNotEmpty()) throw ValidationException(v)
        return n
    }
}
