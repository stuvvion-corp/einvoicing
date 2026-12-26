package org.stuvvion.einvoicing.document.application.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.einvoicing.document.application.port.input.EmitInvoiceUseCase
import org.stuvvion.einvoicing.document.application.port.output.*
import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.document.domain.service.DocumentStateMachine
import org.stuvvion.einvoicing.document.domain.service.InvoiceCalculator
import org.stuvvion.einvoicing.document.domain.service.InvoiceValidator
import org.stuvvion.einvoicing.shared.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Service
class EmitInvoiceService(
    private val documents: DocumentRepository,
    private val artifacts: ArtifactRepository,
    private val events: EventRepository,
    private val issuers: IssuerRepository,
    private val xmlBuilder: InvoiceXmlBuilder,
    private val xsd: XsdValidator,
    private val signer: XmlSigner,
    private val entitlements: EntitlementsPort,
    private val serializer: RequestSerializer,
    private val tx: TransactionalOperator,
    private val clock: Clock,
    private val props: org.stuvvion.einvoicing.config.EinvoicingProperties,
    private val quota: PlanQuota,
    private val buyers: BuyerDirectory,
) : EmitInvoiceUseCase {

    private val random = SecureRandom()

    override suspend fun emit(ctx: RequestContext, emissionPointId: UUID, idempotencyKey: String, data: InvoiceData): FiscalDocument {
        val org = ctx.organizationId
        entitlements.requireInvoicing(org)

        val requestJson = serializer.toJson(data)
        val hash = sha256Hex(requestJson.toByteArray(Charsets.UTF_8) + emissionPointId.toString().toByteArray())

        documents.findByIdempotencyKey(org, idempotencyKey)?.let { (existing, prevHash) ->
            if (prevHash != hash) throw ConflictException("idempotencyKey reutilizada con un cuerpo distinto")
            return existing
        }

        val (point, establishment, issuer) = issuers.findEmissionPoint(org, emissionPointId) ?: throw NotFoundException("punto de emisión no encontrado")
        if (!point.active || !establishment.active || !issuer.active) throw ConflictException("emisor, establecimiento o punto de emisión inactivo")
        val cert = issuers.activeCertificate(org, issuer.id) ?: throw ConflictException("el emisor no tiene certificado activo")
        val now = Instant.now(clock)
        if (!cert.isValidAt(now)) throw ConflictException("el certificado de firma está vencido o aún no es vigente")
        quota.requireDocumentQuota(org, issuer.environment == SriEnvironment.PRODUCTION)

        val totals = InvoiceCalculator.calculate(data)
        InvoiceValidator.validate(data, totals)

        val issued = tx.executeAndAwait {
            val seq = documents.nextSequential(org, point.id, DocumentType.FACTURA, issuer.environment)
            val key = AccessKey.generate(
                data.issueDate, DocumentType.FACTURA, issuer.ruc, issuer.environment,
                establishment.code, point.code, seq, numericCode(),
            )
            val schemaVersion = props.sri.invoiceSchemaVersion
            val doc = FiscalDocument(
                id = UUID.randomUUID(), organizationId = org, issuerId = issuer.id, emissionPointId = point.id,
                type = DocumentType.FACTURA, environment = issuer.environment, sequential = seq, accessKey = key,
                schemaVersion = schemaVersion, state = DocumentState.GENERATED, taxStatus = TaxStatus.NONE,
                authorizationNumber = null, authorizedAt = null,
                buyerIdType = data.buyer.idType, buyerId = data.buyer.id, buyerName = data.buyer.name,
                total = totals.grandTotal, attempts = 0, nextAttemptAt = null,
                deadlineAt = null, lastError = null, version = 0, createdAt = now, updatedAt = now,
            )
            documents.insert(doc, requestJson, hash, idempotencyKey)
            events.append(org, doc.id, "CREATED", null, DocumentState.GENERATED, correlationId = ctx.correlationId)

            val xml = xmlBuilder.build(issuer, establishment, point, doc, data, totals)
            val errors = xsd.validate(xml, schemaVersion)
            if (errors.isNotEmpty()) throw ValidationException(errors.map { "xsd: $it" })
            artifacts.save(org, doc.id, "XML_ORIGINAL", xml)

            // La firma es CPU-bound: fuera del event loop.
            val signed = withContext(Dispatchers.Default) { signer.sign(org, issuer.id, xml) }
            artifacts.save(org, doc.id, "XML_SIGNED", signed)

            DocumentStateMachine.require(DocumentState.GENERATED, DocumentState.SIGNED)
            val signedDoc = doc.copy(
                state = DocumentState.SIGNED,
                nextAttemptAt = now,
                deadlineAt = null,
                version = doc.version + 1,
            )
            check(documents.updateState(signedDoc, doc.version)) { "conflicto de versión al firmar" }
            events.append(org, doc.id, "SIGNED", DocumentState.GENERATED, DocumentState.SIGNED, correlationId = ctx.correlationId)
            signedDoc
        }!!
        // Fuera de la transacción: si guardar el contacto falla, el comprobante ya emitido no cambia.
        buyers.remember(org, data.buyer)
        return issued
    }

    private fun numericCode(): String = (random.nextInt(100_000_000)).toString().padStart(8, '0')

    private fun sha256Hex(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
