package org.stuvvion.einvoicing.sri.received.application

import org.slf4j.LoggerFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.einvoicing.document.application.port.output.SriAuthorization
import org.stuvvion.einvoicing.document.application.port.output.SriGateway
import org.stuvvion.einvoicing.document.domain.model.AccessKey
import org.stuvvion.einvoicing.document.domain.model.SriEnvironment
import org.stuvvion.einvoicing.sri.received.application.SriCredentialsRequiredException
import org.stuvvion.einvoicing.sri.received.application.port.output.SriPortalException
import org.stuvvion.einvoicing.sri.received.application.port.output.SriReceivedPortal
import org.stuvvion.einvoicing.sri.received.application.port.output.SriReceivedRow
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.shared.NotFoundException
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.io.ByteArrayInputStream
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

data class SriSyncRequest(val issuerId: UUID, val dateFrom: LocalDate, val dateTo: LocalDate)
data class SriSyncCreated(val id: UUID, val status: String)
data class SriSyncStatus(
    val id: UUID, val status: String, val totalFound: Int, val importedCount: Int,
    val duplicateCount: Int, val errorCode: String?, val createdAt: OffsetDateTime,
    val startedAt: OffsetDateTime?, val finishedAt: OffsetDateTime?,
)
private data class ClaimedSync(val id: UUID, val organizationId: UUID, val issuerId: UUID, val from: LocalDate, val to: LocalDate)
private data class IssuerSriData(val ruc: String, val environment: Int)
private data class ReceivedXmlData(
    val supplierId: String, val supplierName: String, val number: String,
    val issueDate: LocalDate, val total: BigDecimal, val type: String,
)

/** Orquesta la extracción de comprobantes recibidos. La contraseña solo existe en memoria durante el login. */
@Service
class SriReceivedSyncService(
    private val db: DatabaseClient,
    private val tx: TransactionalOperator,
    private val credentials: SriReceivedCredentialService,
    private val portal: SriReceivedPortal,
    private val sri: SriGateway,
    private val downloads: SriDownloadRepository,
) {
    private val log = LoggerFactory.getLogger(SriReceivedSyncService::class.java)

    suspend fun request(org: UUID, actor: String, body: SriSyncRequest): SriSyncCreated {
        if (body.dateFrom.isAfter(body.dateTo)) throw ConflictException("dateFrom debe ser anterior o igual a dateTo")
        if (body.dateFrom.isBefore(LocalDate.now().minusYears(5))) throw ConflictException("el rango máximo de consulta es cinco años")
        if (body.dateTo.isAfter(LocalDate.now().plusDays(1))) throw ConflictException("dateTo no puede estar en el futuro")
        val owns = db.sql("SELECT 1 FROM einvoicing.issuer WHERE organization_id=:o AND id=:i AND jurisdiction='EC'")
            .bind("o", org).bind("i", body.issuerId).map { 1 }.one().awaitSingleOrNull()
        if (owns == null) throw NotFoundException("emisor ecuatoriano no encontrado")
        val id = UUID.randomUUID()
        db.sql(
            "INSERT INTO einvoicing.sri_received_sync (id,organization_id,issuer_id,date_from,date_to,status,requested_by) " +
                "VALUES (:id,:org,:issuer,:from,:to,'PENDING',:actor)"
        ).bind("id", id).bind("org", org).bind("issuer", body.issuerId).bind("from", body.dateFrom)
            .bind("to", body.dateTo).bind("actor", actor.take(200)).fetch().rowsUpdated().awaitSingle()
        return SriSyncCreated(id, "PENDING")
    }

    suspend fun status(org: UUID, id: UUID): SriSyncStatus =
        db.sql(
            "SELECT id,status,total_found,imported_count,duplicate_count,error_code,created_at,started_at,finished_at " +
                "FROM einvoicing.sri_received_sync WHERE organization_id=:org AND id=:id"
        ).bind("org", org).bind("id", id).map { r ->
            SriSyncStatus(
                r.get("id", UUID::class.java)!!, r.get("status", String::class.java)!!.trim(),
                r.get("total_found", Number::class.java)!!.toInt(), r.get("imported_count", Number::class.java)!!.toInt(),
                r.get("duplicate_count", Number::class.java)!!.toInt(), r.get("error_code", String::class.java)?.trim(),
                r.get("created_at", OffsetDateTime::class.java)!!, r.get("started_at", OffsetDateTime::class.java),
                r.get("finished_at", OffsetDateTime::class.java),
            )
        }.one().awaitSingleOrNull() ?: throw NotFoundException("sincronización SRI no encontrada")

    /** Claim atómico; varias instancias usan SKIP LOCKED y no ejecutan el mismo sync. */
    suspend fun claimNext(): UUID? = tx.executeAndAwait {
        db.sql(
            "UPDATE einvoicing.sri_received_sync SET status='PENDING',started_at=NULL " +
                "WHERE status IN ('AUTHENTICATING','EXTRACTING','DOWNLOADING','PROCESSING') AND updated_at < now() - interval '10 minutes'"
        ).fetch().rowsUpdated().awaitSingle()
        db.sql(
            "UPDATE einvoicing.sri_received_sync SET status='AUTHENTICATING',started_at=now(),updated_at=now() " +
                "WHERE id=(SELECT id FROM einvoicing.sri_received_sync WHERE status='PENDING' ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED) RETURNING id"
        ).map { r -> r.get("id", UUID::class.java)!! }.one().awaitSingleOrNull()
    }

    suspend fun process(id: UUID) {
        val job = db.sql(
            "SELECT id,organization_id,issuer_id,date_from,date_to FROM einvoicing.sri_received_sync WHERE id=:id AND status='AUTHENTICATING'"
        ).bind("id", id).map { r ->
            ClaimedSync(r.get("id", UUID::class.java)!!, r.get("organization_id", UUID::class.java)!!,
                r.get("issuer_id", UUID::class.java)!!, r.get("date_from", LocalDate::class.java)!!, r.get("date_to", LocalDate::class.java)!!)
        }.one().awaitSingleOrNull() ?: return
        var imported = 0
        var duplicates = 0
        var partial = false
        try {
            val issuer = db.sql("SELECT ruc,environment FROM einvoicing.issuer WHERE organization_id=:o AND id=:i")
                .bind("o", job.organizationId).bind("i", job.issuerId).map { r ->
                    IssuerSriData(r.get("ruc", String::class.java)!!.trim(), r.get("environment", Number::class.java)!!.toInt())
                }.one().awaitSingleOrNull() ?: throw NotFoundException("emisor no encontrado")
            val material = credentials.openForSync(job.organizationId, job.issuerId)
            val fetched = try {
                val additional = material.additionalId.toString(Charsets.UTF_8)
                val password = material.password.toString(Charsets.UTF_8)
                val heartbeat = CoroutineScope(Dispatchers.IO).launch {
                    while (isActive) {
                        delay(60_000)
                        update(job.id, "AUTHENTICATING")
                    }
                }
                try {
                    portal.authenticateAndFetch(issuer.ruc, additional, password, job.from, job.to)
                } finally {
                    heartbeat.cancel()
                }
            } finally {
                material.additionalId.fill(0)
                material.password.fill(0)
            }
            val rows = fetched.rows
            partial = fetched.incompleteMonths > 0
            credentials.markAuthentication(job.organizationId, job.issuerId, true)
            update(job.id, "EXTRACTING", total = rows.size)
            val environment = if (issuer.environment == 1) SriEnvironment.TEST else SriEnvironment.PRODUCTION
            val pendingRows = mutableListOf<SriReceivedRow>()
            for (row in rows) {
                update(job.id, "DOWNLOADING", total = rows.size, imported = imported, duplicates = duplicates)
                val key = runCatching { AccessKey.parse(row.accessKey) }.getOrNull()
                if (key == null) { partial = true; continue }
                when (val auth = sri.authorize(environment, key)) {
                    is SriAuthorization.Authorized -> {
                        val signedXml = extractSignedXml(auth.xml)
                        val data = parseDocumentXml(signedXml, key.value)
                        if (data == null) { partial = true; continue }
                        val inserted = store(job, key.value, data, signedXml)
                        if (inserted) imported++ else duplicates++
                    }
                    SriAuthorization.NotFound, SriAuthorization.InProcess -> pendingRows += row
                    is SriAuthorization.NotAuthorized, is SriAuthorization.Uncertain -> pendingRows += row
                }
            }
            // Segundo pase: el SRI puede tardar en indexar una autorización. Se vuelve a consultar
            // lo pendiente después de terminar el primer lote, sin detener el resto de documentos.
            val unresolvedRows = mutableListOf<SriReceivedRow>()
            for (row in pendingRows) {
                update(job.id, "DOWNLOADING", total = rows.size, imported = imported, duplicates = duplicates)
                val key = runCatching { AccessKey.parse(row.accessKey) }.getOrNull()
                if (key == null) {
                    partial = true
                    continue
                }
                when (val auth = sri.authorize(environment, key)) {
                    is SriAuthorization.Authorized -> {
                        val signedXml = extractSignedXml(auth.xml)
                        val data = parseDocumentXml(signedXml, key.value)
                        if (data == null) partial = true
                        else {
                            val inserted = store(job, key.value, data, signedXml)
                            if (inserted) imported++ else duplicates++
                        }
                    }
                    SriAuthorization.NotFound, SriAuthorization.InProcess,
                    is SriAuthorization.NotAuthorized, is SriAuthorization.Uncertain -> unresolvedRows += row
                }
            }
            // Último fallback: el Laravel descargaba el XML desde la tabla JSF cuando SOAP no
            // encontraba todavía la autorización. Se reutiliza la sesión efímera ya autenticada.
            for (row in unresolvedRows) {
                update(job.id, "DOWNLOADING", total = rows.size, imported = imported, duplicates = duplicates)
                // Un 500 o corte del portal no debe tumbar el sync: la clave queda en cola.
                val portalXml = runCatching { portal.downloadReceivedXmlFallback(fetched.session, row.accessKey) }.getOrNull()
                if (portalXml == null) {
                    downloads.enqueue(job.organizationId, job.issuerId, row.accessKey, "el SRI no entregó el XML")
                    partial = true
                    continue
                }
                val signedXml = extractSignedXml(portalXml)
                val data = parseDocumentXml(signedXml, row.accessKey)
                if (data == null) {
                    partial = true
                    continue
                }
                val inserted = store(job, row.accessKey, data, signedXml)
                if (inserted) imported++ else duplicates++
            }
            val finalStatus = if (partial) "PARTIAL" else "COMPLETED"
            update(job.id, finalStatus, total = rows.size, imported = imported, duplicates = duplicates, finished = true)
        } catch (e: SriCredentialsRequiredException) {
            update(job.id, "REQUIRES_USER_ACTION", imported = imported, duplicates = duplicates, error = e.errorCode, finished = true)
        } catch (e: SriPortalException) {
            if (e.code == "SRI_CREDENTIALS_REJECTED") {
                credentials.markAuthentication(job.organizationId, job.issuerId, false, e.code)
                update(job.id, "REQUIRES_USER_ACTION", imported = imported, duplicates = duplicates, error = e.code, finished = true)
            } else if (e.code == "SRI_REQUIRES_USER_ACTION") {
                credentials.markRequiresUserAction(job.organizationId, job.issuerId, e.code)
                update(job.id, "REQUIRES_USER_ACTION", imported = imported, duplicates = duplicates, error = e.code, finished = true)
            } else {
                update(job.id, "FAILED", imported = imported, duplicates = duplicates, error = e.code, finished = true)
            }
        } catch (e: Exception) {
            // Sin el mensaje: puede llevar URL con datos de sesión del SRI. La pila dice dónde falló.
            log.warn("sri sync failed id={} cause={} at={}", job.id, e.javaClass.name, e.stackTrace.take(12).joinToString(" < "))
            update(job.id, "FAILED", imported = imported, duplicates = duplicates, error = e.javaClass.simpleName.uppercase().take(64), finished = true)
        }
    }

    private suspend fun store(job: ClaimedSync, key: String, data: ReceivedXmlData, xml: ByteArray): Boolean {
        val digest = MessageDigest.getInstance("SHA-256").digest(xml).joinToString("") { "%02x".format(it) }
        val count = db.sql(
            "INSERT INTO einvoicing.received_document (id,organization_id,issuer_id,access_key,doc_type,supplier_id,supplier_name," +
                "number,issue_date,total,support_code,xml,xml_sha256,source,authorization_status) " +
                "VALUES (:id,:org,:issuer,:key,:type,:supplier,:name,:number,:date,:total,'01',:xml,:hash,'SRI_PORTAL','AUTHORIZED') " +
                "ON CONFLICT (organization_id,access_key) DO NOTHING"
        ).bind("id", UUID.randomUUID()).bind("org", job.organizationId).bind("issuer", job.issuerId)
            .bind("key", key).bind("type", data.type).bind("supplier", data.supplierId)
            .bind("name", data.supplierName.ifBlank { data.supplierId }).bind("number", data.number)
            .bind("date", data.issueDate).bind("total", data.total).bind("xml", xml).bind("hash", digest)
            .fetch().rowsUpdated().awaitSingle()
        return count == 1L
    }

    /** Parser XML endurecido contra XXE; pertenece a aplicación y no depende del adaptador XML. */
    private fun parseSecureXml(bytes: ByteArray): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        return builder.parse(ByteArrayInputStream(bytes))
    }

    /** El adaptador SOAP devuelve el sobre <autorizacion>; la tabla conserva el XML firmado original. */
    private fun extractSignedXml(authorizationXml: ByteArray): ByteArray = try {
        val envelope = parseSecureXml(authorizationXml)
        val embedded = envelope.getElementsByTagNameNS("*", "comprobante").item(0)?.textContent?.trim()
        if (embedded.isNullOrBlank()) authorizationXml else embedded.toByteArray(Charsets.UTF_8)
    } catch (_: Exception) { authorizationXml }

    private fun parseDocumentXml(signedXml: ByteArray, accessKey: String): ReceivedXmlData? = try {
        val document = parseSecureXml(signedXml)
        fun first(name: String): org.w3c.dom.Element? =
            document.getElementsByTagName(name).item(0) as? org.w3c.dom.Element
                ?: document.getElementsByTagNameNS("*", name).item(0) as? org.w3c.dom.Element
        fun value(parent: org.w3c.dom.Element?, name: String): String? =
            parent?.getElementsByTagName(name)?.item(0)?.textContent?.trim()
                ?: parent?.getElementsByTagNameNS("*", name)?.item(0)?.textContent?.trim()
        val info = first("infoTributaria") ?: return null
        val embeddedAccessKey = value(info, "claveAcceso")
        if (embeddedAccessKey != null && embeddedAccessKey != accessKey) return null
        val supplier = value(info, "ruc")?.takeIf { it.matches(Regex("[0-9]{13}")) } ?: return null
        val supplierName = value(info, "razonSocial") ?: value(info, "nombreComercial") ?: supplier
        val establishment = value(info, "estab").orEmpty()
        val point = value(info, "ptoEmi").orEmpty()
        val sequential = value(info, "secuencial").orEmpty()
        if (establishment.isBlank() || point.isBlank() || sequential.isBlank()) return null
        val total = listOf("importeTotal", "totalModificacion", "totalComprobantes", "totalSinImpuestos")
            .firstNotNullOfOrNull { value(first("infoFactura") ?: first("infoLiquidacionCompra") ?: first("infoNotaCredito") ?: first("infoCompRetencion") ?: first("infoGuiaRemision") ?: info, it)?.toBigDecimalOrNull() }
            ?: BigDecimal.ZERO
        val dateText = value(first("infoFactura") ?: first("infoLiquidacionCompra") ?: first("infoNotaCredito") ?: first("infoCompRetencion") ?: first("infoGuiaRemision"), "fechaEmision")
        val date = dateText?.let { runCatching { LocalDate.parse(it, DateTimeFormatter.ofPattern("dd/MM/yyyy")) }.getOrNull() }
            ?: runCatching { LocalDate.parse(accessKey.substring(0, 8), DateTimeFormatter.ofPattern("ddMMyyyy")) }.getOrNull()
            ?: return null
        ReceivedXmlData(supplier, supplierName, "$establishment-$point-$sequential", date, total,
            value(info, "codDoc")?.takeIf { it.length == 2 } ?: "00")
    } catch (_: Exception) { null }

    private suspend fun update(
        id: UUID, status: String, total: Int? = null, imported: Int? = null, duplicates: Int? = null,
        error: String? = null, finished: Boolean = false,
    ) {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        var sql = "UPDATE einvoicing.sri_received_sync SET status=:status,updated_at=:now"
        if (total != null) sql += ",total_found=:total"
        if (imported != null) sql += ",imported_count=:imported"
        if (duplicates != null) sql += ",duplicate_count=:duplicates"
        if (error != null) sql += ",error_code=:error"
        if (finished) sql += ",finished_at=:finished"
        sql += " WHERE id=:id"
        var spec = db.sql(sql).bind("status", status).bind("now", now).bind("id", id)
        if (total != null) spec = spec.bind("total", total)
        if (imported != null) spec = spec.bind("imported", imported)
        if (duplicates != null) spec = spec.bind("duplicates", duplicates)
        if (error != null) spec = spec.bind("error", error)
        if (finished) spec = spec.bind("finished", now)
        spec.fetch().rowsUpdated().awaitSingle()
    }
}
