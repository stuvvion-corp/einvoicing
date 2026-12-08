package org.stuvvion.einvoicing.cl.application

import org.stuvvion.einvoicing.cl.domain.*
import org.stuvvion.einvoicing.shared.RequestContext
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Datos del emisor chileno (tabla issuer con jurisdiction='CL'). */
data class ClIssuerInfo(
    val id: UUID, val organizationId: UUID, val rut: String, val legalName: String, val giro: String, val acteco: Int, val address: String,
    val comuna: String, val environment: Int, val resolutionNumber: Int, val resolutionDate: LocalDate, val active: Boolean,
)

/** Folio asignado atómicamente más el CAF (sellado) del que salió. `remaining` = folios que quedan en ese CAF tras la asignación. */
data class AssignedFolio(val cafId: UUID, val folio: Long, val remaining: Long, val sealedCaf: ByteArray, val issuerId: UUID)

data class CafSummary(val id: UUID, val documentType: Int, val folioFrom: Long, val folioTo: Long, val nextFolio: Long, val environment: Int, val active: Boolean) {
    val remaining: Long get() = folioTo - nextFolio + 1
}

enum class ClState(val terminal: Boolean) {
    SIGNED(false), SUBMITTING(false), SUBMISSION_UNCERTAIN(false), SUBMITTED(false), PROCESSING(false),
    ACCEPTED(true), ACCEPTED_WITH_ISSUES(true), REJECTED(true), FAILED(true),
}

data class ClDocument(
    val id: UUID, val organizationId: UUID, val issuerId: UUID, val cafId: UUID, val type: Int, val environment: Int, val folio: Long,
    val state: ClState, val trackId: String?, val siiStatus: String?, val receiverRut: String, val receiverName: String,
    val net: Long, val vat: Long, val total: Long, val attempts: Int, val lastError: String?, val version: Int, val createdAt: Instant,
)

interface ClRepository {
    suspend fun findIssuer(org: UUID, id: UUID): ClIssuerInfo?
    suspend fun insertCaf(org: UUID, issuerId: UUID, type: Int, from: Long, to: Long, authorizedOn: LocalDate, env: Int, sealedCaf: ByteArray, sealedKey: ByteArray): UUID
    suspend fun cafOverlaps(issuerId: UUID, type: Int, env: Int, from: Long, to: Long): Boolean
    suspend fun listCafs(org: UUID, issuerId: UUID): List<CafSummary>
    /** Un solo UPDATE…RETURNING: dos solicitudes concurrentes jamás reciben el mismo folio. null si no quedan folios. */
    suspend fun assignFolio(org: UUID, issuerId: UUID, type: Int, env: Int): AssignedFolio?
    suspend fun findByIdempotencyKey(org: UUID, key: String): Pair<ClDocument, String>?
    suspend fun insertDocument(doc: ClDocument, requestHash: String, idempotencyKey: String)
    suspend fun findDocument(org: UUID, id: UUID): ClDocument?
    suspend fun updateDocument(doc: ClDocument, expectedVersion: Int, nextAttemptAt: Instant?): Boolean
    suspend fun saveArtifact(org: UUID, documentId: UUID, kind: String, content: ByteArray)
    suspend fun latestArtifact(org: UUID, documentId: UUID, kind: String): ByteArray?
    /** Documentos pendientes vencidos; arrienda cada fila 5 minutos (FOR UPDATE SKIP LOCKED) para varias instancias. */
    suspend fun claimDue(now: Instant, limit: Int): List<ClDocument>
    suspend fun list(org: UUID, limit: Int): List<ClDocument>
}

interface EmitDteUseCase { suspend fun emit(ctx: RequestContext, issuerId: UUID, idempotencyKey: String, draft: DteDraft): ClDocument }
interface UploadCafUseCase {
    suspend fun upload(ctx: RequestContext, issuerId: UUID, fileBytes: ByteArray): CafSummary
    suspend fun stock(ctx: RequestContext, issuerId: UUID): List<CafSummary>
}

/** Cuerpo de emisión: igual que DteData pero sin folio ni emisor (los fija el servidor). */
data class DteDraft(val type: DteType, val issueDate: LocalDate, val receiver: ClReceiverData, val lines: List<DteLine>, val references: List<DteReference> = emptyList(), val transport: ClTransport? = null)

/** Metadatos del CAF leídos del archivo AUTORIZACION (sin exponer la clave en claro fuera del adaptador). */
data class CafInfo(val rutEmisor: String, val tipoDte: Int, val desde: Long, val hasta: Long, val fechaAutorizacion: String, val privateKeyEncoded: ByteArray)

/** Criptografía de Chile detrás de un puerto (la capa de aplicación no conoce adaptadores). */
interface ClCryptoPort {
    fun parseCaf(bytes: ByteArray): CafInfo
    fun seal(plain: ByteArray, org: UUID, issuerId: UUID): ByteArray
    /** Construye el DTE con TED usando el CAF sellado y lo firma con el certificado sellado del emisor. Devuelve el XML firmado. */
    suspend fun buildAndSign(org: UUID, issuerId: UUID, data: DteData, totals: DteTotals, sealedCaf: ByteArray, now: java.time.LocalDateTime): ByteArray
    /** Envuelve el DTE firmado en EnvioDTE, firma el SetDTE y devuelve el sobre listo para subir al SII. */
    suspend fun signEnvio(org: UUID, issuerId: UUID, issuer: ClIssuerInfo, signedDte: String, type: Int, now: java.time.LocalDateTime): ByteArray
    /** RUT del titular del certificado (quien "envía" al SII); si no se puede leer del certificado, el RUT del emisor. */
    suspend fun senderRut(org: UUID, issuerId: UUID, fallback: String): String
    /** Firma la semilla del SII (getToken) con el certificado del emisor. */
    suspend fun signSeed(org: UUID, issuerId: UUID, seed: String): String
}
