package org.stuvvion.einvoicing.certificate.enrollment.application

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.audit.AuditLog
import org.stuvvion.einvoicing.audit.Outcome
import org.stuvvion.einvoicing.certificate.*
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.application.port.output.IssuerRepository
import org.stuvvion.einvoicing.shared.*
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Solicitud de certificados al proveedor. Cada envío gasta saldo de STUVVION y el proveedor no es idempotente: la fila se guarda
 * antes de llamar, un resultado incierto se concilia por identificación y nunca se reenvía solo.
 */
@Service
class CertificateRequestService(
    private val provider: CertificateProviderPort,
    private val requests: CertificateRequestRepository,
    private val issuers: IssuerRepository,
    private val audit: AuditLog,
    props: EinvoicingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val allowed = props.uanataca.allowedOrganizations.toSet()
    private val zone = ZoneId.of("America/Guayaquil")

    suspend fun products(ctx: RequestContext): List<CertificateProduct> {
        requireEnabled(ctx.organizationId)
        return available { provider.products() }
    }

    suspend fun list(ctx: RequestContext, issuerId: UUID): List<CertificateRequest> {
        issuer(ctx, issuerId)
        return requests.list(ctx.organizationId, issuerId)
    }

    suspend fun submit(ctx: RequestContext, issuerId: UUID, key: String, application: CertificateApplication): CertificateRequest {
        val org = ctx.organizationId
        requireEnabled(org)
        if (key.isBlank() || key.length > 100) throw ValidationException(listOf("Idempotency-Key: de 1 a 100 caracteres"))
        val issuer = issuer(ctx, issuerId)
        val hash = application.fingerprint(issuerId)
        requests.findByKey(org, key)?.let { return replay(it, hash) }

        val now = Instant.now(clock)
        application.violations(issuer.ruc, now.atZone(zone).toLocalDate()).takeIf { it.isNotEmpty() }?.let { throw ValidationException(it) }
        val product = application.data.productId
        if (available { provider.products() }.none { it.id == product }) throw ValidationException(listOf("productId: producto no disponible"))

        val row = CertificateRequest(UUID.randomUUID(), org, issuerId, key, hash, product, application.data.identification,
            CertificateRequestStatus.SUBMITTING, null, null, null, ctx.actorId, now, now)
        if (!requests.insert(row)) {
            requests.findByKey(org, key)?.let { return replay(it, hash) }
            throw ConflictException("el emisor ya tiene una solicitud de certificado en curso")
        }
        // Si el cliente se desconecta, el envío y el registro del resultado terminan igual.
        return withContext(NonCancellable) { send(row, application, issuer.ruc.takeIf { application.data.company != null }) }
    }

    private suspend fun send(row: CertificateRequest, application: CertificateApplication, companyRuc: String?): CertificateRequest = try {
        val ref = provider.submit(application, companyRuc)
        advance(row, CertificateRequestStatus.IN_REVIEW, reference = ref) ?: row
    } catch (e: ProviderRejectedException) {
        advance(row, CertificateRequestStatus.FAILED, detail = "el proveedor no aceptó la solicitud")
        throw ValidationException(listOf(e.message ?: "el proveedor no aceptó la solicitud"))
    } catch (e: ProviderNotAvailableException) {
        advance(row, CertificateRequestStatus.FAILED, detail = "no se envió: proveedor no disponible")
        throw UpstreamUnavailableException("el proveedor de certificados no está disponible; no se envió la solicitud")
    } catch (e: Exception) {
        log.warn("solicitud de certificado {} con resultado incierto: {}", row.id, e.javaClass.simpleName)
        advance(row, CertificateRequestStatus.UNCERTAIN, detail = "sin confirmación del proveedor; se verificará automáticamente") ?: row
    }

    /** Una pasada de seguimiento. Uanataca no tiene webhooks y pide consultar como máximo cada 30 minutos. */
    suspend fun poll(): Int {
        if (ProviderCapability.OPERATION_STATUS !in provider.capabilities()) return 0
        val now = Instant.now(clock)
        val due = requests.claimDue(now, now.minus(POLL_EVERY), now.minus(STALE_AFTER), 50)
        var changed = 0
        for (r in due) try {
            if (if (r.providerReference == null) reconcile(r, now) else refresh(r, r.providerReference)) changed++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("seguimiento de certificado {}: {}", r.id, e.javaClass.simpleName)
        }
        return changed
    }

    private suspend fun refresh(r: CertificateRequest, ref: UUID): Boolean {
        val record = provider.find(ref) ?: return false
        val next = CertificateRequestStatus.fromProvider(record.rawStatus)
        if (next == r.status && record.rawStatus == r.providerStatus) return false
        return advance(r, next, ref, record.rawStatus) != null
    }

    private suspend fun reconcile(r: CertificateRequest, now: Instant): Boolean {
        val candidates = provider.findByHolder(r.holderIdentification).filter {
            it.identification == r.holderIdentification && it.productId == r.productId &&
                it.requestedAt?.isAfter(r.createdAt.minus(CLOCK_SKEW)) == true && !requests.isLinked(it.reference)
        }
        val match = candidates.singleOrNull()
        return when {
            match != null -> advance(r, CertificateRequestStatus.fromProvider(match.rawStatus), match.reference, match.rawStatus) != null
            candidates.isNotEmpty() -> {
                log.error("ALERTA certificado: la solicitud {} coincide con {} registros del proveedor; requiere revisión manual", r.id, candidates.size)
                false
            }
            r.createdAt.isBefore(now.minus(GIVE_UP_AFTER)) ->
                advance(r, CertificateRequestStatus.FAILED, detail = "el proveedor no registró la solicitud; puede enviarla de nuevo") != null
            else -> false
        }
    }

    private suspend fun advance(
        r: CertificateRequest, to: CertificateRequestStatus, reference: UUID? = null, raw: String? = null, detail: String? = null,
    ): CertificateRequest? {
        val next = r.copy(status = to, providerReference = reference, providerStatus = raw, detail = detail, updatedAt = Instant.now(clock))
        if (!requests.update(next, r.status)) return null
        audit.record(Actor(r.organizationId, "system:certificate-requests", null, null), "certificate_request.${to.name.lowercase()}", "certificate_request",
            r.id.toString(), if (to == CertificateRequestStatus.FAILED) Outcome.FAILURE else Outcome.SUCCESS, "emisor ${r.issuerId}")
        return next
    }

    private fun replay(existing: CertificateRequest, hash: String): CertificateRequest =
        if (existing.requestHash == hash) existing else throw ConflictException("la Idempotency-Key ya se usó con otra solicitud")

    private fun requireEnabled(org: UUID) {
        if (ProviderCapability.ISSUE_CERTIFICATE !in provider.capabilities() || org !in allowed)
            throw ForbiddenException("la solicitud de certificados no está habilitada para su organización; cargue su P12")
    }

    private suspend fun issuer(ctx: RequestContext, id: UUID) = issuers.findIssuer(ctx.organizationId, id) ?: throw NotFoundException("emisor no encontrado")

    private suspend fun <T> available(block: suspend () -> T): T = try { block() } catch (e: ProviderNotAvailableException) {
        throw UpstreamUnavailableException("el proveedor de certificados no está disponible")
    }

    companion object {
        val POLL_EVERY: Duration = Duration.ofMinutes(30)
        private val STALE_AFTER = Duration.ofMinutes(10)
        private val GIVE_UP_AFTER = Duration.ofHours(2)
        private val CLOCK_SKEW = Duration.ofMinutes(5)
    }
}
