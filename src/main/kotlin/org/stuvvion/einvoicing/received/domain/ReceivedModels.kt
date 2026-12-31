package org.stuvvion.einvoicing.received.domain

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

enum class ReceivedSyncStatus {
    PENDING,
    PROCESSED,
    ERROR
}

data class SriPortalCredential(
    val orgId: UUID,
    val ruc: String,
    val encryptedPassword: String,
    val active: Boolean = true,
    val lastSyncAt: Instant? = null,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

data class ReceivedDocument(
    val accessKey: String,
    val orgId: UUID,
    val status: ReceivedSyncStatus = ReceivedSyncStatus.PENDING,
    val authorizationNumber: String? = null,
    val authorizationDate: String? = null,
    val issuerRuc: String? = null,
    val issuerName: String? = null,
    val docCode: String? = null,
    val totalAmount: BigDecimal? = null,
    val rawXml: String? = null,
    val attempts: Int = 0,
    val errorDetail: String? = null,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)
