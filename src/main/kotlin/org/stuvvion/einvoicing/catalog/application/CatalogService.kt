package org.stuvvion.einvoicing.catalog.application

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ValidationException
import java.math.BigDecimal
import java.util.UUID

data class CatalogItem(val id: UUID, val code: String, val name: String, val kind: String, val unitPrice: BigDecimal, val vatRate: String, val active: Boolean)
data class CatalogInput(val code: String, val name: String, val kind: String = "PRODUCT", val unitPrice: BigDecimal = BigDecimal.ZERO, val vatRate: String = "FIFTEEN")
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

data class CatalogPage(val items: List<CatalogItem>, val total: Long)

interface CatalogRepository {
    suspend fun search(org: UUID, q: String?, limit: Int, offset: Int): CatalogPage
    suspend fun find(org: UUID, id: UUID): CatalogItem?
    /** Mayor número usado en códigos `PREFIJO-n`, incluidos los ítems eliminados; 0 si no hay ninguno. */
    suspend fun lastCodeNumber(org: UUID, prefix: String): Int
    suspend fun existsCode(org: UUID, code: String, exceptId: UUID?): Boolean
    suspend fun insert(org: UUID, i: CatalogInput): UUID
    suspend fun update(org: UUID, id: UUID, i: CatalogInput): Boolean
    suspend fun deactivate(org: UUID, id: UUID): Boolean
}

@Service
class CatalogService(private val repo: CatalogRepository) {
    /** Nombres válidos del enum de tarifas de IVA del dominio; se compara por texto para no acoplar el catálogo al modelo de comprobantes. */
    private val rates = setOf("ZERO", "FIVE", "TWELVE", "FOURTEEN", "FIFTEEN", "NOT_SUBJECT", "EXEMPT", "THIRTEEN")

    suspend fun search(org: UUID, q: String?, limit: Int, offset: Int) =
        repo.search(org, q?.trim()?.takeIf { it.isNotEmpty() }, limit.coerceIn(1, 100), offset.coerceAtLeast(0))

    suspend fun get(org: UUID, id: UUID) = repo.find(org, id) ?: throw NotFoundException("producto no encontrado")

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

    suspend fun delete(org: UUID, id: UUID) { if (!repo.deactivate(org, id)) throw NotFoundException("producto no encontrado") }

    private fun check(i: CatalogInput): CatalogInput {
        val v = mutableListOf<String>()
        val n = i.copy(code = i.code.trim(), name = i.name.trim())
        if (n.code.isEmpty() || n.code.length > 25) v += "código obligatorio (máx. 25)"
        if (n.name.isEmpty() || n.name.length > 300) v += "nombre obligatorio (máx. 300)"
        if (n.kind !in setOf("PRODUCT", "SERVICE")) v += "tipo inválido"
        if (n.unitPrice.signum() < 0) v += "el precio no puede ser negativo"
        if (n.vatRate !in rates) v += "tarifa de IVA inválida"
        if (v.isNotEmpty()) throw ValidationException(v)
        return n
    }
}
