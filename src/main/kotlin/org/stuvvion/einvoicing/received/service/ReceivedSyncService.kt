package org.stuvvion.einvoicing.received.service

import org.stuvvion.einvoicing.received.domain.ReceivedDocument
import org.stuvvion.einvoicing.received.domain.ReceivedSyncStatus
import org.stuvvion.einvoicing.received.domain.SriPortalCredential
import org.stuvvion.einvoicing.received.port.ReceivedDocumentRepositoryPort
import org.stuvvion.einvoicing.received.port.SriCredentialRepositoryPort
import org.stuvvion.einvoicing.received.port.SriPortalScraperPort
import org.stuvvion.einvoicing.received.port.SriSoapAuthorizationPort
import org.stuvvion.einvoicing.received.port.VaultCipherPort
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.w3c.dom.Document
import org.xml.sax.InputSource
import java.io.StringReader
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

@Service
class ReceivedSyncService(
    private val credentialRepository: SriCredentialRepositoryPort,
    private val documentRepository: ReceivedDocumentRepositoryPort,
    private val vaultCipher: VaultCipherPort,
    private val scraperPort: SriPortalScraperPort,
    private val soapPort: SriSoapAuthorizationPort
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val soapSemaphore = Semaphore(8)

    suspend fun savePortalCredentials(orgId: UUID, ruc: String, plainPassword: String): SriPortalCredential {
        val encrypted = vaultCipher.encrypt(plainPassword)
        return credentialRepository.upsert(
            SriPortalCredential(
                orgId = orgId,
                ruc = ruc.trim(),
                encryptedPassword = encrypted,
                active = true
            )
        )
    }

    suspend fun triggerKeyCollectionForOrg(orgId: UUID, year: String, month: String, day: String): Int {
        val cred = credentialRepository.findByOrgId(orgId)
            ?: throw IllegalStateException("La organización $orgId no tiene credenciales del portal SRI configuradas")

        val plainPassword = vaultCipher.decrypt(cred.encryptedPassword)
        val keys = scraperPort.scrapeAccessKeys(cred.ruc, plainPassword, year, month, day)

        var newCount = 0
        for (key in keys) {
            if (!documentRepository.existsByAccessKey(key)) {
                documentRepository.save(ReceivedDocument(accessKey = key, orgId = orgId))
                newCount++
            }
        }
        credentialRepository.markSynced(orgId)
        log.info("Org {}: {} claves extraídas del portal, {} nuevas encoladas", orgId, keys.size, newCount)
        return newCount
    }

    suspend fun collectKeysForAllActiveOrgs(year: String, month: String, day: String) {
        credentialRepository.findAllActive().collect { cred ->
            runCatching {
                triggerKeyCollectionForOrg(cred.orgId, year, month, day)
            }.onFailure { ex ->
                log.error("Error recolectando claves SRI para org {}: {}", cred.orgId, ex.message)
            }
        }
    }

    suspend fun processPendingBatch() = coroutineScope {
        val pending = documentRepository.findPendingBatch(limit = 50, maxAttempts = 5).toList()
        if (pending.isEmpty()) return@coroutineScope

        pending.map { doc ->
            async {
                soapSemaphore.withPermit {
                    downloadAndPersistSingle(doc)
                }
            }
        }.awaitAll()
    }

    suspend fun retryDocument(orgId: UUID, accessKey: String): ReceivedDocument? {
        val existing = documentRepository.findByAccessKeyAndOrgId(accessKey, orgId) ?: return null
        val reset = existing.copy(
            status = ReceivedSyncStatus.PENDING,
            attempts = 0,
            errorDetail = null,
            updatedAt = Instant.now()
        )
        return documentRepository.save(reset)
    }

    fun listDocuments(orgId: UUID, status: ReceivedSyncStatus?, page: Int, size: Int): Flow<ReceivedDocument> {
        val safeSize = size.coerceIn(1, 200)
        val offset = (page.coerceAtLeast(0).toLong()) * safeSize
        return documentRepository.findByOrgId(orgId, status, safeSize, offset)
    }

    suspend fun getDocument(orgId: UUID, accessKey: String): ReceivedDocument? =
        documentRepository.findByAccessKeyAndOrgId(accessKey, orgId)

    private suspend fun downloadAndPersistSingle(doc: ReceivedDocument) {
        val res = soapPort.fetchAuthorizedXml(doc.accessKey)
        if (!res.authorized || res.cleanXml == null) {
            val nextAttempts = doc.attempts + 1
            documentRepository.save(
                doc.copy(
                    attempts = nextAttempts,
                    status = if (nextAttempts >= 5) ReceivedSyncStatus.ERROR else ReceivedSyncStatus.PENDING,
                    errorDetail = res.errorReason,
                    updatedAt = Instant.now()
                )
            )
            return
        }

        val meta = extractInvoiceMetadata(res.cleanXml)
        documentRepository.save(
            doc.copy(
                status = ReceivedSyncStatus.PROCESSED,
                authorizationNumber = res.authorizationNumber,
                authorizationDate = res.authorizationDate,
                issuerRuc = meta.ruc,
                issuerName = meta.razonSocial,
                docCode = meta.codDoc,
                totalAmount = meta.total,
                rawXml = res.cleanXml,
                errorDetail = null,
                updatedAt = Instant.now()
            )
        )
    }

    private data class ParsedXmlMeta(
        val ruc: String?,
        val razonSocial: String?,
        val codDoc: String?,
        val total: BigDecimal?
    )

    private fun extractInvoiceMetadata(xml: String): ParsedXmlMeta {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
            }
            val doc: Document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            fun tag(name: String) = doc.getElementsByTagName(name).takeIf { it.length > 0 }?.item(0)?.textContent

            val totalStr = tag("importeTotal") ?: tag("valorTotal")
            ParsedXmlMeta(
                ruc = tag("ruc"),
                razonSocial = tag("razonSocial"),
                codDoc = tag("codDoc"),
                total = totalStr?.trim()?.toBigDecimalOrNull()
            )
        }.getOrDefault(ParsedXmlMeta(null, null, null, null))
    }
}
