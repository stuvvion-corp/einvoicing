package org.stuvvion.einvoicing.sri.received.application

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.output.SriAuthorization
import org.stuvvion.einvoicing.document.application.port.output.SriGateway
import org.stuvvion.einvoicing.document.domain.model.AccessKey
import org.stuvvion.einvoicing.document.domain.model.SriEnvironment
import org.stuvvion.einvoicing.report.ParsedVoucher
import org.stuvvion.einvoicing.report.ReportService
import org.stuvvion.einvoicing.shared.EinvoicingException
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.sri.received.application.port.output.SriPortalException
import org.stuvvion.einvoicing.sri.received.application.port.output.SriReceivedPortal
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

data class SriKeyImport(val voucher: ParsedVoucher?, val pending: Boolean)

/** Descarga por clave de acceso: intento inmediato y, si el SRI falla, cola durable con reintentos. */
@Service
class SriDownloadService(
    private val repo: SriDownloadRepository,
    private val reports: ReportService,
    private val sri: SriGateway,
    private val portal: SriReceivedPortal,
    private val credentials: SriReceivedCredentialService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    suspend fun importByKey(org: UUID, issuerId: UUID, accessKey: String): SriKeyImport {
        if (!Regex("\\d{49}").matches(accessKey)) throw ValidationException(listOf("la clave de acceso tiene 49 dígitos"))
        val key = runCatching { AccessKey.parse(accessKey) }.getOrElse { throw ValidationException(listOf("la clave de acceso no es válida")) }
        if (!repo.ownsIssuer(org, issuerId)) throw NotFoundException("emisor no encontrado")
        if (repo.isImported(org, accessKey)) return SriKeyImport(null, false)
        return when (val result = sri.authorize(environment(accessKey), key)) {
            is SriAuthorization.Authorized -> SriKeyImport(reports.import(org, issuerId, result.xml), false)
            is SriAuthorization.NotAuthorized -> throw ValidationException(listOf("el SRI reporta el comprobante como NO AUTORIZADO"))
            else -> {
                repo.enqueue(org, issuerId, accessKey, reason(result))
                SriKeyImport(null, true)
            }
        }
    }

    suspend fun pending(org: UUID, issuerId: UUID) = repo.open(org, issuerId)

    /** Procesa un trabajo vencido. Devuelve false si la cola no tiene nada que hacer. */
    suspend fun processNext(): Boolean {
        val job = repo.claimNext() ?: return false
        try {
            val result = sri.authorize(environment(job.accessKey), AccessKey.parse(job.accessKey))
            if (result is SriAuthorization.NotAuthorized) {
                repo.finish(job.id, "FAILED", "NO AUTORIZADO")
                return true
            }
            val xml = (result as? SriAuthorization.Authorized)?.xml
                ?: if (job.attempts % PORTAL_EVERY == 0) fromPortal(job) else null
            if (xml != null) {
                reports.import(job.organizationId, job.issuerId, xml)
                repo.finish(job.id, "DONE")
            } else if (result == SriAuthorization.NotFound && job.attempts >= MAX_NOT_FOUND) {
                repo.finish(job.id, "FAILED", "el SRI no tiene un comprobante autorizado con esa clave")
            } else {
                repo.retry(job.id, backoff(job.attempts), reason(result))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: EinvoicingException) {
            repo.finish(job.id, "FAILED", e.message)
        } catch (e: Exception) {
            log.warn("descarga SRI id={} intento={} falló: {}", job.id, job.attempts, e.javaClass.name)
            repo.retry(job.id, backoff(job.attempts), e.javaClass.simpleName)
        }
        return true
    }

    private suspend fun fromPortal(job: SriDownloadJob): ByteArray? {
        try {
            val ruc = repo.portalContext(job.organizationId, job.issuerId) ?: return null
            val material = credentials.openForSync(job.organizationId, job.issuerId)
            try {
                val date = LocalDate.parse(job.accessKey.substring(0, 8), DateTimeFormatter.ofPattern("ddMMyyyy"))
                return withContext(Dispatchers.IO) {
                    val fetched = portal.authenticateAndFetch(
                        ruc, material.additionalId.toString(Charsets.UTF_8), material.password.toString(Charsets.UTF_8), date, date,
                    )
                    portal.downloadReceivedXmlFallback(fetched.session, job.accessKey)
                }
            } finally {
                material.additionalId.fill(0)
                material.password.fill(0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SriCredentialsRequiredException) {
            return null
        } catch (e: SriPortalException) {
            if (e.code == "SRI_CREDENTIALS_REJECTED") credentials.markAuthentication(job.organizationId, job.issuerId, false, e.code)
            log.info("fallback portal SRI no disponible id={} code={}", job.id, e.code)
            return null
        }
    }

    private fun environment(accessKey: String) = if (accessKey[23] == '2') SriEnvironment.PRODUCTION else SriEnvironment.TEST

    private fun reason(result: SriAuthorization) = when (result) {
        is SriAuthorization.Uncertain -> "el SRI no respondió"
        SriAuthorization.NotFound -> "el SRI aún no devuelve el comprobante"
        SriAuthorization.InProcess -> "autorización en proceso"
        else -> "pendiente"
    }

    private fun backoff(attempts: Int): Duration =
        Duration.ofMinutes(BACKOFF_MINUTES[(attempts - 1).coerceIn(0, BACKOFF_MINUTES.lastIndex)])

    private companion object {
        val BACKOFF_MINUTES = longArrayOf(1, 5, 15, 30, 60, 180, 360)
        const val PORTAL_EVERY = 3
        /** ~2 semanas al ritmo máximo. Los fallos de transporte no tienen tope. */
        const val MAX_NOT_FOUND = 60
    }
}
