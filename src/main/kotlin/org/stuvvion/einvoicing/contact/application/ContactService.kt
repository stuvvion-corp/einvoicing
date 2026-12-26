package org.stuvvion.einvoicing.contact.application

import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ConflictException
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.contact.domain.EcuadorId
import org.stuvvion.einvoicing.shared.Spreadsheet
import org.stuvvion.einvoicing.shared.ValidationException
import java.time.Instant
import java.util.UUID

data class Contact(
    val id: UUID, val kind: String, val idType: String, val identification: String, val legalName: String,
    val tradeName: String?, val email: String?, val phone: String?, val address: String?, val active: Boolean, val updatedAt: Instant,
)
data class ContactInput(
    val kind: String = "CUSTOMER", val idType: String, val identification: String, val legalName: String,
    val tradeName: String? = null, val email: String? = null, val phone: String? = null, val address: String? = null,
)
data class ContactPage(val items: List<Contact>, val total: Long)
data class ImportResult(val created: Int, val updated: Int, val errors: List<String>)

interface ContactRepository {
    suspend fun search(org: UUID, q: String?, kind: String?, limit: Int, offset: Int): ContactPage
    suspend fun find(org: UUID, id: UUID): Contact?
    suspend fun findByIdentification(org: UUID, idType: String, identification: String): Contact?
    suspend fun insert(org: UUID, c: ContactInput): UUID
    suspend fun update(org: UUID, id: UUID, c: ContactInput): Boolean
    suspend fun deactivate(org: UUID, id: UUID): Boolean
}

@Service
class ContactService(private val repo: ContactRepository) {
    suspend fun search(org: UUID, q: String?, kind: String?, limit: Int, offset: Int) =
        repo.search(org, q?.trim()?.takeIf { it.isNotEmpty() }, kind, limit.coerceIn(1, 100), offset.coerceAtLeast(0))

    suspend fun get(org: UUID, id: UUID) = repo.find(org, id) ?: throw NotFoundException("contacto no encontrado")

    suspend fun create(org: UUID, c: ContactInput): UUID {
        val n = normalize(c)
        if (repo.findByIdentification(org, n.idType, n.identification) != null)
            throw ConflictException("ya existe un contacto con esa identificación")
        return repo.insert(org, n)
    }

    suspend fun update(org: UUID, id: UUID, c: ContactInput) {
        if (!repo.update(org, id, normalize(c))) throw NotFoundException("contacto no encontrado")
    }

    suspend fun delete(org: UUID, id: UUID) {
        if (!repo.deactivate(org, id)) throw NotFoundException("contacto no encontrado")
    }

    /**
     * Importación desde Excel o CSV: cabecera `tipo_id,identificacion,razon_social,nombre_comercial,email,telefono,direccion`.
     * Crea o actualiza por identificación. Sin tipo, se deduce del número.
     */
    suspend fun importRows(org: UUID, rows: List<List<String>>): ImportResult {
        var created = 0; var updated = 0; val errors = mutableListOf<String>()
        rows.drop(1).take(Spreadsheet.MAX_ROWS).forEachIndexed { i, f ->
            val cell = { n: Int -> f.getOrNull(n)?.trim().orEmpty() }
            try {
                // Excel quita el cero inicial de cédulas y RUC escritos como número.
                val raw = cell(1)
                val id = if ((raw.length == 9 || raw.length == 12) && raw.all { it.isDigit() }) "0$raw" else raw
                val input = ContactInput(
                    idType = cell(0).let { if (it.length == 1) "0$it" else it }.ifEmpty { EcuadorId.detectType(id) ?: "" },
                    identification = id, legalName = cell(2), tradeName = cell(3).ifEmpty { null }, email = cell(4).ifEmpty { null },
                    phone = cell(5).ifEmpty { null }, address = cell(6).ifEmpty { null },
                )
                val n = normalize(input)
                val existing = repo.findByIdentification(org, n.idType, n.identification)
                if (existing == null) { repo.insert(org, n); created++ } else { repo.update(org, existing.id, n); updated++ }
            } catch (e: ValidationException) {
                errors += "línea ${i + 2}: ${e.violations.joinToString("; ")}"
            }
        }
        if (rows.size - 1 > Spreadsheet.MAX_ROWS) errors += "se procesaron solo las primeras ${Spreadsheet.MAX_ROWS} filas"
        return ImportResult(created, updated, errors)
    }

    /**
     * Guarda al comprador de un comprobante: lo crea si no existe y completa correo o dirección que faltaban.
     * No modifica datos ya guardados ni revive un contacto eliminado. El consumidor final no se guarda.
     */
    suspend fun remember(org: UUID, idType: String, identification: String, legalName: String, email: String?, address: String?) {
        if (idType == EcuadorId.FINAL_CONSUMER) return
        val existing = repo.findByIdentification(org, idType, identification.trim())
        if (existing == null) {
            repo.insert(org, normalize(ContactInput(idType = idType, identification = identification, legalName = legalName, email = email, address = address)))
        } else if (existing.active && ((existing.email == null && !email.isNullOrBlank()) || (existing.address == null && !address.isNullOrBlank()))) {
            repo.update(org, existing.id, normalize(ContactInput(
                existing.kind, existing.idType, existing.identification, existing.legalName, existing.tradeName,
                existing.email ?: email, existing.phone, existing.address ?: address,
            )))
        }
    }

    private fun normalize(c: ContactInput): ContactInput {
        val v = mutableListOf<String>()
        val n = c.copy(
            identification = c.identification.trim(), legalName = c.legalName.trim(),
            tradeName = c.tradeName?.trim()?.ifEmpty { null }, email = c.email?.trim()?.ifEmpty { null },
            phone = c.phone?.trim()?.ifEmpty { null }, address = c.address?.trim()?.ifEmpty { null },
        )
        v += EcuadorId.validate(n.idType, n.identification)
        if (n.legalName.isEmpty()) v += "la razón social es obligatoria"
        if (n.legalName.length > 300) v += "razón social demasiado larga"
        if (n.kind !in setOf("CUSTOMER", "SUPPLIER", "BOTH")) v += "tipo de contacto inválido"
        if (n.email != null && !Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(n.email)) v += "email inválido"
        if (v.isNotEmpty()) throw ValidationException(v)
        return n
    }
}
