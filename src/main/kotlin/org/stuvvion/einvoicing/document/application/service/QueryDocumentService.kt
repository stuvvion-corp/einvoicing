package org.stuvvion.einvoicing.document.application.service

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.input.QueryDocumentUseCase
import org.stuvvion.einvoicing.document.application.port.output.ArtifactRepository
import org.stuvvion.einvoicing.document.application.port.output.DocumentRepository
import org.stuvvion.einvoicing.document.domain.model.FiscalDocument
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.RequestContext
import org.stuvvion.einvoicing.shared.ValidationException
import java.time.Instant
import java.util.Base64
import java.util.UUID

@Service
class QueryDocumentService(
    private val documents: DocumentRepository,
    private val artifacts: ArtifactRepository,
) : QueryDocumentUseCase {

    private val kinds = setOf("XML_ORIGINAL", "XML_SIGNED", "XML_AUTHORIZED")

    override suspend fun get(ctx: RequestContext, id: UUID): FiscalDocument =
        documents.findById(ctx.organizationId, id) ?: throw NotFoundException("documento no encontrado")

    override suspend fun xml(ctx: RequestContext, id: UUID, kind: String): ByteArray {
        if (kind !in kinds) throw ValidationException(listOf("kind debe ser uno de $kinds"))
        get(ctx, id) // verifica pertenencia al tenant
        return artifacts.latest(ctx.organizationId, id, kind) ?: throw NotFoundException("artefacto no disponible")
    }

    override suspend fun list(ctx: RequestContext, limit: Int, cursor: String?): Pair<List<FiscalDocument>, String?> {
        val n = limit.coerceIn(1, 100)
        val c = cursor?.let { decode(it) }
        val rows = documents.list(ctx.organizationId, n + 1, c)
        val page = rows.take(n)
        val next = if (rows.size > n) page.last().let { encode(it.createdAt, it.id) } else null
        return page to next
    }

    private fun encode(t: Instant, id: UUID) =
        Base64.getUrlEncoder().withoutPadding().encodeToString("${t.epochSecond}.${t.nano}|$id".toByteArray())

    private fun decode(s: String): Pair<Instant, UUID> = try {
        val (ts, id) = String(Base64.getUrlDecoder().decode(s)).split("|")
        val (sec, nano) = ts.split(".")
        Instant.ofEpochSecond(sec.toLong(), nano.toLong()) to UUID.fromString(id)
    } catch (e: Exception) { throw ValidationException(listOf("cursor inválido")) }
}
