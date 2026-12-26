package org.stuvvion.einvoicing.issuer.application

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.cl.domain.Rut
import org.stuvvion.einvoicing.document.application.port.output.EntitlementsPort
import org.stuvvion.einvoicing.document.domain.model.DocumentType
import org.stuvvion.einvoicing.shared.*
import org.stuvvion.einvoicing.shared.crypto.CertificateMetadata
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class CertificateStatus(val metadata: CertificateMetadata, val daysToExpiry: Long, val expiringSoon: Boolean)

@Service
class IssuerAdminService(
    private val repo: IssuerAdminRepository,
    private val store: CertificateStore,
    private val entitlements: EntitlementsPort,
    private val clock: Clock,
    private val quota: org.stuvvion.einvoicing.document.application.service.PlanQuota,
) {
    suspend fun createIssuer(ctx: RequestContext, n: NewIssuer): UUID {
        entitlements.requireInvoicing(ctx.organizationId)
        val v = mutableListOf<String>()
        when (n.jurisdiction) {
            "EC" -> if (!n.taxId.matches(Regex("^[0-9]{13}$"))) v += "RUC debe tener 13 dígitos"
            "CL" -> {
                if (!Rut.isValid(n.taxId)) v += "RUT inválido (dígito verificador)"
                if (n.clGiro.isNullOrBlank() || n.clActeco == null || n.clComuna.isNullOrBlank()) v += "Chile requiere giro, código de actividad económica y comuna"
            }
            else -> v += "jurisdicción no soportada: ${n.jurisdiction} (EC, CL)"
        }
        if (n.legalName.isBlank() || n.matrixAddress.isBlank()) v += "razón social y dirección son obligatorias"
        if (n.environment !in 1..2) v += "environment debe ser 1 (pruebas) o 2 (producción)"
        if (v.isNotEmpty()) throw ValidationException(v)
        quota.requireIssuerSlot(ctx.organizationId)
        return repo.createIssuer(ctx.organizationId, n.copy(taxId = if (n.jurisdiction == "CL") Rut.normalize(n.taxId) else n.taxId))
    }

    /** Las secuencias son por ambiente: producción empieza su propia numeración. */
    suspend fun changeEnvironment(ctx: RequestContext, issuerId: UUID, environment: Int) {
        entitlements.requireInvoicing(ctx.organizationId)
        requireOwn(ctx, issuerId)
        if (environment !in 1..2) throw ValidationException(listOf("environment debe ser 1 (pruebas) o 2 (producción)"))
        if (environment == 2) {
            val cert = repo.certificateMetadata(ctx.organizationId, issuerId)
            val now = Instant.now(clock)
            if (cert == null || now.isBefore(cert.notBefore) || now.isAfter(cert.notAfter)) {
                throw ConflictException("para pasar a producción el emisor necesita un certificado de firma vigente")
            }
        }
        repo.updateEnvironment(ctx.organizationId, issuerId, environment)
    }

    suspend fun createEstablishment(ctx: RequestContext, issuerId: UUID, code: String, address: String): UUID {
        requireOwn(ctx, issuerId)
        if (!code.matches(Regex("^[0-9]{3}$"))) throw ValidationException(listOf("code debe tener 3 dígitos"))
        return repo.createEstablishment(ctx.organizationId, issuerId, code, address)
    }

    /** Sin código, toma el siguiente del establecimiento (001, 002…). */
    suspend fun createEmissionPoint(ctx: RequestContext, issuerId: UUID, establishmentId: UUID, code: String?): UUID {
        requireOwn(ctx, issuerId)
        if (code != null && !code.matches(Regex("^[0-9]{3}$"))) throw ValidationException(listOf("code debe tener 3 dígitos"))
        quota.requireEmissionPointSlot(ctx.organizationId)
        return repo.createEmissionPoint(ctx.organizationId, issuerId, establishmentId, code)
    }

    suspend fun sequences(ctx: RequestContext, issuerId: UUID, pointId: UUID): Map<String, Long> {
        requireOwn(ctx, issuerId)
        return repo.sequences(ctx.organizationId, issuerId, pointId)
    }

    /** Para quien ya facturaba con otro sistema (p. ej. el Facturador SRI): indica el último número que emitió. */
    suspend fun raiseSequences(ctx: RequestContext, issuerId: UUID, pointId: UUID, last: Map<String, Long>) {
        entitlements.requireInvoicing(ctx.organizationId)
        requireOwn(ctx, issuerId)
        val valid = DocumentType.entries.map { it.code }.toSet()
        if (last.keys.any { it !in valid } || last.values.any { it !in 0..999_999_999 }) {
            throw ValidationException(listOf("secuencial inválido (0 a 999999999 por tipo de comprobante)"))
        }
        repo.raiseSequences(ctx.organizationId, issuerId, pointId, last)
    }

    /** Alta única del certificado: la contraseña se verifica aquí y nunca más se solicita al emitir. */
    suspend fun uploadCertificate(ctx: RequestContext, issuerId: UUID, p12: ByteArray, password: CharArray): CertificateStatus {
        requireOwn(ctx, issuerId)
        try {
            val meta = store.replaceActive(ctx.organizationId, issuerId, p12, password, ctx.actorId)
            return status(meta)
        } finally {
            password.fill('\u0000')
        }
    }

    suspend fun certificateStatus(ctx: RequestContext, issuerId: UUID): CertificateStatus {
        requireOwn(ctx, issuerId)
        return status(repo.certificateMetadata(ctx.organizationId, issuerId) ?: throw NotFoundException("el emisor no tiene certificado activo"))
    }

    private fun status(m: CertificateMetadata): CertificateStatus {
        val days = Duration.between(Instant.now(clock), m.notAfter).toDays()
        return CertificateStatus(m, days, days < 30)
    }

    private suspend fun requireOwn(ctx: RequestContext, issuerId: UUID) {
        repo.jurisdictionOf(ctx.organizationId, issuerId) ?: throw NotFoundException("emisor no encontrado")
    }
}
