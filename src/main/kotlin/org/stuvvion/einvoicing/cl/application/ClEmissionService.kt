package org.stuvvion.einvoicing.cl.application

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.einvoicing.cl.domain.*
import org.stuvvion.einvoicing.document.application.port.output.EntitlementsPort
import org.stuvvion.einvoicing.document.application.port.output.RequestSerializer
import org.stuvvion.einvoicing.shared.*
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * Emisión de DTE Chile (33/34/56/61/52): valida, asigna folio atómico del CAF, construye el XML con TED, firma (XMLDSig RSA-SHA1) con
 * el certificado sellado y deja el documento SIGNED para que ClProcessService lo envíe al SII. Todo en UNA transacción: si algo
 * falla, el folio no se consume. ESTADO: escrito, sin compilar ni probar en maullin (POR VALIDAR contra los XSD del SII).
 */
@Service
@ConditionalOnProperty("einvoicing.chile.enabled", havingValue = "true")
class ClEmissionService(
    private val repo: ClRepository,
    private val crypto: ClCryptoPort,
    private val entitlements: EntitlementsPort,
    private val quota: org.stuvvion.einvoicing.document.application.service.PlanQuota,
    private val serializer: RequestSerializer,
    private val tx: TransactionalOperator,
    private val clock: Clock,
) : EmitDteUseCase {
    private val zone = ZoneId.of("America/Santiago")

    override suspend fun emit(ctx: RequestContext, issuerId: UUID, idempotencyKey: String, draft: DteDraft): ClDocument {
        val org = ctx.organizationId
        entitlements.requireInvoicing(org)
        val hash = sha256(serializer.toJsonAny(draft).toByteArray(Charsets.UTF_8) + issuerId.toString().toByteArray())
        repo.findByIdempotencyKey(org, idempotencyKey)?.let { (existing, prev) ->
            if (prev != hash) throw ConflictException("idempotencyKey reutilizada con un cuerpo distinto")
            return existing
        }
        val issuer = repo.findIssuer(org, issuerId) ?: throw NotFoundException("emisor chileno no encontrado")
        if (!issuer.active) throw ConflictException("emisor inactivo")
        quota.requireDocumentQuota(org, issuer.environment == 2)
        val now = LocalDateTime.now(clock.withZone(zone))
        val preview = DteData(draft.type, 0, draft.issueDate, ClIssuerData(issuer.rut, issuer.legalName, issuer.giro, issuer.acteco, issuer.address, issuer.comuna),
            draft.receiver.copy(rut = Rut.normalize(draft.receiver.rut)), draft.lines, draft.references, draft.transport)
        val errors = DteValidator.validate(preview)
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val totals = DteCalculator.calculate(draft.type, draft.lines)

        return tx.executeAndAwait {
            val assigned = repo.assignFolio(org, issuerId, draft.type.code, issuer.environment)
                ?: throw ConflictException("no hay folios disponibles para el tipo ${draft.type.code}: cargue un CAF nuevo")
            val data = preview.copy(folio = assigned.folio)
            val signed = crypto.buildAndSign(org, issuerId, data, totals, assigned.sealedCaf, now)
            val doc = ClDocument(UUID.randomUUID(), org, issuerId, assigned.cafId, draft.type.code, issuer.environment, assigned.folio, ClState.SIGNED, null, null,
                data.receiver.rut, data.receiver.name.take(100), totals.net + totals.exempt, totals.vat, totals.total, 0, null, 0, Instant.now(clock))
            repo.insertDocument(doc, hash, idempotencyKey)
            repo.saveArtifact(org, doc.id, "DTE_XML", signed)
            doc
        }!!
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
