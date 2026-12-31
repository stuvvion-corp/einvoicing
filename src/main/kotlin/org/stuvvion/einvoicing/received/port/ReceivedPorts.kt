package org.stuvvion.einvoicing.received.port

import org.stuvvion.einvoicing.received.domain.ReceivedDocument
import org.stuvvion.einvoicing.received.domain.ReceivedSyncStatus
import org.stuvvion.einvoicing.received.domain.SriPortalCredential
import kotlinx.coroutines.flow.Flow
import java.util.UUID

interface VaultCipherPort {
    fun encrypt(plainText: String): String
    fun decrypt(cipherTextBase64: String): String
}

interface CaptchaSolverPort {
    suspend fun solveRecaptchaV2(pageUrl: String, siteKey: String): String
}

interface SriPortalScraperPort {
    suspend fun scrapeAccessKeys(
        ruc: String,
        password: String,
        year: String,
        month: String,
        day: String
    ): Set<String>
}

interface SriSoapAuthorizationPort {
    suspend fun fetchAuthorizedXml(accessKey: String): SoapAuthorizationResult
}

data class SoapAuthorizationResult(
    val authorized: Boolean,
    val authorizationNumber: String? = null,
    val authorizationDate: String? = null,
    val cleanXml: String? = null,
    val errorReason: String? = null
)

interface SriCredentialRepositoryPort {
    suspend fun upsert(credential: SriPortalCredential): SriPortalCredential
    suspend fun findByOrgId(orgId: UUID): SriPortalCredential?
    fun findAllActive(): Flow<SriPortalCredential>
    suspend fun markSynced(orgId: UUID)
}

interface ReceivedDocumentRepositoryPort {
    suspend fun existsByAccessKey(accessKey: String): Boolean
    suspend fun save(document: ReceivedDocument): ReceivedDocument
    suspend fun findByAccessKeyAndOrgId(accessKey: String, orgId: UUID): ReceivedDocument?
    fun findByOrgId(orgId: UUID, status: ReceivedSyncStatus?, limit: Int, offset: Long): Flow<ReceivedDocument>
    fun findPendingBatch(limit: Int, maxAttempts: Int): Flow<ReceivedDocument>
}
