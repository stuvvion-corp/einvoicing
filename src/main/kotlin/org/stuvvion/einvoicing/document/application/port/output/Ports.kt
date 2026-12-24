package org.stuvvion.einvoicing.document.application.port.output

import org.stuvvion.einvoicing.document.domain.model.*
import org.stuvvion.einvoicing.issuer.domain.model.*
import java.time.Instant
import java.util.UUID

interface DocumentRepository {
    suspend fun findById(org: UUID, id: UUID): FiscalDocument?
    suspend fun findByIdempotencyKey(org: UUID, key: String): Pair<FiscalDocument, String>? // (doc, request_hash)
    suspend fun insert(doc: FiscalDocument, requestJson: String, requestHash: String, idempotencyKey: String)
    /** Actualización optimista por `version`. Devuelve false si otro proceso cambió el documento. */
    suspend fun updateState(doc: FiscalDocument, expectedVersion: Int): Boolean
    suspend fun list(org: UUID, limit: Int, cursor: Pair<Instant, UUID>?): List<FiscalDocument>
    suspend fun claimDue(now: Instant, limit: Int): List<FiscalDocument> // FOR UPDATE SKIP LOCKED
    suspend fun nextSequential(org: UUID, emissionPointId: UUID, type: DocumentType, env: SriEnvironment): Int
}

interface ArtifactRepository {
    suspend fun save(org: UUID, documentId: UUID, kind: String, content: ByteArray)
    suspend fun latest(org: UUID, documentId: UUID, kind: String): ByteArray?
}

interface EventRepository {
    suspend fun append(org: UUID, documentId: UUID, type: String, from: DocumentState?, to: DocumentState?, detail: String? = null, correlationId: String? = null)
}

interface IssuerRepository {
    suspend fun findIssuer(org: UUID, id: UUID): Issuer?
    suspend fun findEmissionPoint(org: UUID, id: UUID): Triple<EmissionPoint, Establishment, Issuer>?
    suspend fun activeCertificate(org: UUID, issuerId: UUID): CertificateInfo?
}

/** Firma: el material criptográfico no sale del adaptador. */
interface XmlSigner {
    suspend fun sign(org: UUID, issuerId: UUID, xml: ByteArray): ByteArray
}

interface InvoiceXmlBuilder {
    fun build(issuer: Issuer, establishment: Establishment, point: EmissionPoint, doc: FiscalDocument, data: InvoiceData, totals: InvoiceTotals): ByteArray
}

interface XsdValidator {
    /** Devuelve la lista de errores; vacía si es válido. */
    fun validate(xml: ByteArray, schemaVersion: String): List<String>
    /** Valida contra el XSD del tipo de comprobante indicado (factura, nota, retención, guía, liquidación). */
    fun validate(xml: ByteArray, schemaVersion: String, type: DocumentType): List<String> =
        if (type == DocumentType.FACTURA) validate(xml, schemaVersion) else throw UnsupportedOperationException("sin soporte para $type")
}

sealed interface SriReception {
    data object Received : SriReception
    data class Returned(val messages: List<SriMessage>) : SriReception
    /** Timeout, corte de red, 5xx o respuesta ilegible: el resultado es INCIERTO. */
    data class Uncertain(val reason: String) : SriReception
}

sealed interface SriAuthorization {
    data class Authorized(val number: String, val at: Instant, val xml: ByteArray) : SriAuthorization
    data class NotAuthorized(val messages: List<SriMessage>) : SriAuthorization
    data object InProcess : SriAuthorization
    data object NotFound : SriAuthorization
    data class Uncertain(val reason: String) : SriAuthorization
}

data class SriMessage(val id: String?, val message: String?, val additional: String?, val type: String?)

interface SriGateway {
    suspend fun receive(env: SriEnvironment, signedXml: ByteArray): SriReception
    suspend fun authorize(env: SriEnvironment, accessKey: AccessKey): SriAuthorization
}

/** Permisos y consumo contra Management (fuente única de plan y cuota). */
interface EntitlementsPort {
    suspend fun requireInvoicing(org: UUID)
    /** Qué puede hacer la organización en esta aplicación según su suscripción. */
    suspend fun access(org: UUID): PlanAccess
    /** Límites numéricos del plan. */
    suspend fun limits(org: UUID): PlanLimits
}
/** FULL: plan operable. READ_ONLY: tuvo el producto y está suspendido o cancelado (conserva sus comprobantes). NONE: no lo ha contratado. */
enum class AccessLevel { FULL, READ_ONLY, NONE }
data class PlanAccess(val level: AccessLevel, val reason: String? = null)

/** Null = el plan no fija ese límite. */
data class PlanLimits(val issuers: Long? = null, val emissionPoints: Long? = null, val monthlyDocuments: Long? = null)

/** Lo ya usado, contado en la propia base. */
interface PlanUsagePort {
    suspend fun issuers(org: UUID): Long
    suspend fun emissionPoints(org: UUID): Long
    /** Comprobantes de producción creados desde [since], sin contar los rechazados. */
    suspend fun documentsSince(org: UUID, since: java.time.Instant): Long
}
interface UsageReporter {
    /** Idempotente por eventId (= id del documento). Fallos se reintentan vía outbox, nunca bloquean la emisión. */
    suspend fun reportAuthorized(org: UUID, documentId: UUID)
}
