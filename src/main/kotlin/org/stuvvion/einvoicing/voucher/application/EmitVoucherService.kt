package org.stuvvion.einvoicing.voucher.application

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.einvoicing.document.application.port.output.*
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.document.domain.service.DocumentStateMachine
import org.stuvvion.einvoicing.shared.*
import org.stuvvion.einvoicing.voucher.domain.*
import java.math.BigDecimal
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** Emisión de comprobantes derivados: mismo flujo que la factura (idempotencia, validación XSD, firma con el P12 sellado, outbox de estados). */
@Service
class EmitVoucherService(
    private val documents: DocumentRepository,
    private val artifacts: ArtifactRepository,
    private val events: EventRepository,
    private val issuers: IssuerRepository,
    private val xmlBuilder: VoucherXmlBuilder,
    private val xsd: XsdValidator,
    private val signer: XmlSigner,
    private val entitlements: EntitlementsPort,
    private val quota: org.stuvvion.einvoicing.document.application.service.PlanQuota,
    private val serializer: RequestSerializer,
    private val tx: TransactionalOperator,
    private val clock: Clock,
) : EmitVoucherUseCase {
    private val random = SecureRandom()

    private data class Party(val idType: String, val id: String, val name: String, val total: BigDecimal)

    override suspend fun emit(ctx: RequestContext, emissionPointId: UUID, idempotencyKey: String, data: VoucherData): FiscalDocument {
        val org = ctx.organizationId
        entitlements.requireInvoicing(org)
        if (idempotencyKey.isBlank() || idempotencyKey.length > 100) throw ValidationException(listOf("Idempotency-Key requerido (máx. 100)"))
        VoucherValidator.validate(data)

        val requestJson = serializer.toJsonAny(data)
        val hash = sha256(requestJson.toByteArray(Charsets.UTF_8) + emissionPointId.toString().toByteArray() + data.type.code.toByteArray())
        documents.findByIdempotencyKey(org, idempotencyKey)?.let { (existing, prev) ->
            if (prev != hash) throw ConflictException("idempotencyKey reutilizada con un cuerpo distinto")
            return existing
        }

        val (point, establishment, issuer) = issuers.findEmissionPoint(org, emissionPointId) ?: throw NotFoundException("punto de emisión no encontrado")
        if (!point.active || !establishment.active || !issuer.active) throw ConflictException("emisor, establecimiento o punto de emisión inactivo")
        val cert = issuers.activeCertificate(org, issuer.id) ?: throw ConflictException("el emisor no tiene certificado activo")
        val now = Instant.now(clock)
        if (!cert.isValidAt(now)) throw ConflictException("el certificado de firma está vencido o aún no es vigente")
        // La nota de crédito corrige una factura ya contada: nunca se bloquea por cupo, o quedaría un reembolso sin documento.
        if (data !is CreditNoteData) quota.requireDocumentQuota(org, issuer.environment == SriEnvironment.PRODUCTION)
        val party = party(data)
        val version = VoucherSchemas.versionOf(data.type)

        return tx.executeAndAwait {
            val seq = documents.nextSequential(org, point.id, data.type, issuer.environment)
            val key = AccessKey.generate(data.issueDate, data.type, issuer.ruc, issuer.environment, establishment.code, point.code, seq, (random.nextInt(100_000_000)).toString().padStart(8, '0'))
            val doc = FiscalDocument(
                id = UUID.randomUUID(), organizationId = org, issuerId = issuer.id, emissionPointId = point.id, type = data.type,
                environment = issuer.environment, sequential = seq, accessKey = key, schemaVersion = version, state = DocumentState.GENERATED,
                taxStatus = TaxStatus.NONE, authorizationNumber = null, authorizedAt = null,
                buyerIdType = party.idType, buyerId = party.id, buyerName = party.name, total = party.total,
                attempts = 0, nextAttemptAt = null, deadlineAt = null, lastError = null, version = 0, createdAt = now, updatedAt = now,
            )
            documents.insert(doc, requestJson, hash, idempotencyKey)
            events.append(org, doc.id, "CREATED", null, DocumentState.GENERATED, correlationId = ctx.correlationId)
            val xml = xmlBuilder.build(issuer, establishment, point, doc, data)
            val errors = xsd.validate(xml, version, data.type)
            if (errors.isNotEmpty()) throw ValidationException(errors.map { "xsd: $it" })
            artifacts.save(org, doc.id, "XML_ORIGINAL", xml)
            val signed = withContext(Dispatchers.Default) { signer.sign(org, issuer.id, xml) }
            artifacts.save(org, doc.id, "XML_SIGNED", signed)
            DocumentStateMachine.require(DocumentState.GENERATED, DocumentState.SIGNED)
            val signedDoc = doc.copy(state = DocumentState.SIGNED, nextAttemptAt = now, version = doc.version + 1)
            check(documents.updateState(signedDoc, doc.version)) { "conflicto de versión al firmar" }
            events.append(org, doc.id, "SIGNED", DocumentState.GENERATED, DocumentState.SIGNED, correlationId = ctx.correlationId)
            signedDoc
        }!!
    }

    private fun party(d: VoucherData): Party = when (d) {
        is CreditNoteData -> Party(d.buyer.idType, d.buyer.id, d.buyer.name, VoucherMath.creditNote(d).grandTotal)
        is DebitNoteData -> Party(d.buyer.idType, d.buyer.id, d.buyer.name, VoucherMath.debitNote(d).total)
        is WithholdingData -> Party(d.subjectIdType, d.subjectId, d.subjectName, d.supports.fold(BigDecimal.ZERO) { a, s -> a + VoucherMath.totalWithheld(s) })
        is DispatchGuideData -> Party("NA", d.recipientId, d.recipientName, BigDecimal.ZERO)
        is PurchaseSettlementData -> Party(d.supplier.idType, d.supplier.id, d.supplier.name, VoucherMath.settlement(d).grandTotal)
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
