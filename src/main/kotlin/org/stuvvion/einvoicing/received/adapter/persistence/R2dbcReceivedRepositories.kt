package org.stuvvion.einvoicing.received.adapter.persistence

import org.stuvvion.einvoicing.received.domain.ReceivedDocument
import org.stuvvion.einvoicing.received.domain.ReceivedSyncStatus
import org.stuvvion.einvoicing.received.domain.SriPortalCredential
import org.stuvvion.einvoicing.received.port.ReceivedDocumentRepositoryPort
import org.stuvvion.einvoicing.received.port.SriCredentialRepositoryPort
import io.r2dbc.spi.Row
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.bind
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

@Repository
class R2dbcSriCredentialRepositoryAdapter(
    private val db: DatabaseClient
) : SriCredentialRepositoryPort {

    override suspend fun upsert(credential: SriPortalCredential): SriPortalCredential {
        db.sql(
            """
            INSERT INTO sri_portal_credentials (org_id, ruc, encrypted_password, active, updated_at)
            VALUES (:orgId, :ruc, :encryptedPassword, :active, NOW())
            ON CONFLICT (org_id) DO UPDATE SET
                ruc = EXCLUDED.ruc,
                encrypted_password = EXCLUDED.encrypted_password,
                active = EXCLUDED.active,
                updated_at = NOW()
            """.trimIndent()
        )
            .bind("orgId", credential.orgId)
            .bind("ruc", credential.ruc)
            .bind("encryptedPassword", credential.encryptedPassword)
            .bind("active", credential.active)
            .fetch()
            .rowsUpdated()
            .awaitSingle()

        return findByOrgId(credential.orgId) ?: credential
    }

    override suspend fun findByOrgId(orgId: UUID): SriPortalCredential? =
        db.sql("SELECT * FROM sri_portal_credentials WHERE org_id = :orgId")
            .bind("orgId", orgId)
            .map { row, _ -> row.toCredential() }
            .one()
            .awaitSingleOrNull()

    override fun findAllActive(): Flow<SriPortalCredential> =
        db.sql("SELECT * FROM sri_portal_credentials WHERE active = TRUE")
            .map { row, _ -> row.toCredential() }
            .all()
            .asFlow()

    override suspend fun markSynced(orgId: UUID) {
        db.sql("UPDATE sri_portal_credentials SET last_sync_at = NOW(), updated_at = NOW() WHERE org_id = :orgId")
            .bind("orgId", orgId)
            .fetch()
            .rowsUpdated()
            .awaitSingle()
    }

    private fun Row.toCredential() = SriPortalCredential(
        orgId = get("org_id", UUID::class.java)!!,
        ruc = get("ruc", String::class.java)!!,
        encryptedPassword = get("encrypted_password", String::class.java)!!,
        active = get("active", java.lang.Boolean::class.java)?.booleanValue() ?: true,
        lastSyncAt = get("last_sync_at", OffsetDateTime::class.java)?.toInstant(),
        createdAt = get("created_at", OffsetDateTime::class.java)?.toInstant() ?: Instant.now(),
        updatedAt = get("updated_at", OffsetDateTime::class.java)?.toInstant() ?: Instant.now()
    )
}

@Repository
class R2dbcReceivedDocumentRepositoryAdapter(
    private val db: DatabaseClient
) : ReceivedDocumentRepositoryPort {

    override suspend fun existsByAccessKey(accessKey: String): Boolean {
        val count = db.sql("SELECT COUNT(1) FROM received_documents WHERE access_key = :accessKey")
            .bind("accessKey", accessKey)
            .map { row, _ -> row.get(0, java.lang.Long::class.java)?.toLong() ?: 0L }
            .one()
            .awaitSingleOrNull() ?: 0L
        return count > 0
    }

    override suspend fun save(document: ReceivedDocument): ReceivedDocument {
        db.sql(
            """
            INSERT INTO received_documents (
                access_key, org_id, status, authorization_number, authorization_date,
                issuer_ruc, issuer_name, doc_code, total_amount, raw_xml,
                attempts, error_detail, created_at, updated_at
            ) VALUES (
                :accessKey, :orgId, :status, :authorizationNumber, :authorizationDate,
                :issuerRuc, :issuerName, :docCode, :totalAmount, :rawXml,
                :attempts, :errorDetail, NOW(), NOW()
            )
            ON CONFLICT (access_key) DO UPDATE SET
                status = EXCLUDED.status,
                authorization_number = EXCLUDED.authorization_number,
                authorization_date = EXCLUDED.authorization_date,
                issuer_ruc = EXCLUDED.issuer_ruc,
                issuer_name = EXCLUDED.issuer_name,
                doc_code = EXCLUDED.doc_code,
                total_amount = EXCLUDED.total_amount,
                raw_xml = EXCLUDED.raw_xml,
                attempts = EXCLUDED.attempts,
                error_detail = EXCLUDED.error_detail,
                updated_at = NOW()
            """.trimIndent()
        )
            .bind("accessKey", document.accessKey)
            .bind("orgId", document.orgId)
            .bind("status", document.status.name)
            .bind("authorizationNumber", document.authorizationNumber)
            .bind("authorizationDate", document.authorizationDate)
            .bind("issuerRuc", document.issuerRuc)
            .bind("issuerName", document.issuerName)
            .bind("docCode", document.docCode)
            .bind("totalAmount", document.totalAmount)
            .bind("rawXml", document.rawXml)
            .bind("attempts", document.attempts)
            .bind("errorDetail", document.errorDetail)
            .fetch()
            .rowsUpdated()
            .awaitSingle()

        return document
    }

    override suspend fun findByAccessKeyAndOrgId(accessKey: String, orgId: UUID): ReceivedDocument? =
        db.sql("SELECT * FROM received_documents WHERE access_key = :accessKey AND org_id = :orgId")
            .bind("accessKey", accessKey)
            .bind("orgId", orgId)
            .map { row, _ -> row.toReceivedDocument() }
            .one()
            .awaitSingleOrNull()

    override fun findByOrgId(
        orgId: UUID,
        status: ReceivedSyncStatus?,
        limit: Int,
        offset: Long
    ): Flow<ReceivedDocument> {
        val sql = if (status != null) {
            "SELECT * FROM received_documents WHERE org_id = :orgId AND status = :status ORDER BY created_at DESC LIMIT :limit OFFSET :offset"
        } else {
            "SELECT * FROM received_documents WHERE org_id = :orgId ORDER BY created_at DESC LIMIT :limit OFFSET :offset"
        }

        var spec = db.sql(sql)
            .bind("orgId", orgId)
            .bind("limit", limit)
            .bind("offset", offset)

        if (status != null) {
            spec = spec.bind("status", status.name)
        }

        return spec.map { row, _ -> row.toReceivedDocument() }.all().asFlow()
    }

    override fun findPendingBatch(limit: Int, maxAttempts: Int): Flow<ReceivedDocument> =
        db.sql(
            """
            SELECT * FROM received_documents
            WHERE status = 'PENDING' AND attempts < :maxAttempts
            ORDER BY created_at ASC
            LIMIT :limit
            """.trimIndent()
        )
            .bind("maxAttempts", maxAttempts)
            .bind("limit", limit)
            .map { row, _ -> row.toReceivedDocument() }
            .all()
            .asFlow()

    private fun Row.toReceivedDocument() = ReceivedDocument(
        accessKey = get("access_key", String::class.java)!!,
        orgId = get("org_id", UUID::class.java)!!,
        status = ReceivedSyncStatus.valueOf(get("status", String::class.java)!!),
        authorizationNumber = get("authorization_number", String::class.java),
        authorizationDate = get("authorization_date", String::class.java),
        issuerRuc = get("issuer_ruc", String::class.java),
        issuerName = get("issuer_name", String::class.java),
        docCode = get("doc_code", String::class.java),
        totalAmount = get("total_amount", BigDecimal::class.java),
        rawXml = get("raw_xml", String::class.java),
        attempts = get("attempts", java.lang.Integer::class.java)?.toInt() ?: 0,
        errorDetail = get("error_detail", String::class.java),
        createdAt = get("created_at", OffsetDateTime::class.java)?.toInstant() ?: Instant.now(),
        updatedAt = get("updated_at", OffsetDateTime::class.java)?.toInstant() ?: Instant.now()
    )
}
