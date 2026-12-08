package org.stuvvion.einvoicing.document.domain.model

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class FiscalDocument(
    val id: UUID,
    val organizationId: UUID,
    val issuerId: UUID,
    val emissionPointId: UUID,
    val type: DocumentType,
    val environment: SriEnvironment,
    val sequential: Int,
    val accessKey: AccessKey,
    val schemaVersion: String,
    val state: DocumentState,
    val taxStatus: TaxStatus,
    val authorizationNumber: String?,
    val authorizedAt: Instant?,
    val buyerIdType: String,
    val buyerId: String,
    val buyerName: String,
    val total: BigDecimal,
    val attempts: Int,
    val nextAttemptAt: Instant?,
    val deadlineAt: Instant?,
    val lastError: String?,
    val version: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)
