package org.stuvvion.einvoicing.contact.application

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.contact.domain.EcuadorId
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

    suspend fun get(org: UUID, id: UUID) = repo.find(org, id) ?: throw org.stuvvion.einvoicing.shared.NotFoundException("contacto no encontrado")

    suspend fun create(org: UUID, c: ContactInput): UUID {
        val n = normalize(c)
        if (repo.findByIdentification(org, n.idType, n.identification) != null)
            throw org.stuvvion.einvoicing.shared.ConflictException("ya existe un contacto con esa identificación")
        return repo.insert(org, n)
    }

    suspend fun update(org: UUID, id: UUID, c: ContactInput) {
        if (!repo.update(org, id, normalize(c))) throw org.stuvvion.einvoicing.shared.NotFoundException("contacto no encontrado")
    }

    suspend fun delete(org: UUID, id: UUID) {
        if (!repo.deactivate(org, id)) throw org.stuvvion.einvoicing.shared.NotFoundException("contacto no encontrado")
    }

    /** Importación CSV: cabecera `tipo_id,identificacion,razon_social,nombre_comercial,email,telefono,direccion`. Crea o actualiza por identificación. */
    suspend fun importCsv(org: UUID, csv: String): ImportResult {
        var created = 0; var updated = 0; val errors = mutableListOf<String>()
        val lines = csv.removePrefix("﻿").lines().filter { it.isNotBlank() }
        lines.drop(1).take(2000).forEachIndexed { i, line ->
            val f = CsvLine.parse(line)
            try {
                val input = ContactInput(
                    idType = f.getOrNull(0)?.trim().orEmpty().ifEmpty { EcuadorId.detectType(f.getOrNull(1)?.trim().orEmpty()) ?: "" },
                    identification = f.getOrNull(1)?.trim().orEmpty(), legalName = f.getOrNull(2)?.trim().orEmpty(),
                    tradeName = f.getOrNull(3)?.trim()?.ifEmpty { null }, email = f.getOrNull(4)?.trim()?.ifEmpty { null },
                    phone = f.getOrNull(5)?.trim()?.ifEmpty { null }, address = f.getOrNull(6)?.trim()?.ifEmpty { null },
                )
                val n = normalize(input)
                val existing = repo.findByIdentification(org, n.idType, n.identification)
                if (existing == null) { repo.insert(org, n); created++ } else { repo.update(org, existing.id, n); updated++ }
            } catch (e: ValidationException) {
                errors += "línea ${i + 2}: ${e.violations.joinToString("; ")}"
            }
        }
        if (lines.size - 1 > 2000) errors += "se procesaron solo las primeras 2000 filas"
        return ImportResult(created, updated, errors)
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

/** Parser CSV mínimo con comillas dobles y separador coma o punto y coma. */
internal object CsvLine {
    fun parse(line: String): List<String> {
        val sep = if (line.count { it == ';' } > line.count { it == ',' }) ';' else ','
        val out = mutableListOf<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && line.getOrNull(i + 1) == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == sep && !q -> { out += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}
