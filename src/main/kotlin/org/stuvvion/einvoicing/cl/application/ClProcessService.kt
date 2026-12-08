package org.stuvvion.einvoicing.cl.application

import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.min

/**
 * Envío y conciliación con el SII. Reglas: un fallo de transporte NUNCA es rechazo (SUBMISSION_UNCERTAIN, se reintenta con backoff);
 * un DTE ya subido (con trackId) solo se CONSULTA, jamás se vuelve a subir; "aceptado con reparos" (RPR) no es rechazo. Tras 8
 * intentos inciertos el documento pasa a FAILED para revisión manual (el SII rechaza folios duplicados, así que reenviar es seguro).
 */
@Service
@ConditionalOnProperty("einvoicing.chile.enabled", havingValue = "true")
class ClProcessService(
    private val repo: ClRepository,
    private val sii: SiiGateway,
    private val crypto: ClCryptoPort,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val zone = ZoneId.of("America/Santiago")
    private val maxAttempts = 8

    suspend fun processDue(limit: Int = 20) {
        repo.claimDue(Instant.now(clock), limit).forEach { d ->
            try { process(d) } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("DTE {} falló al procesar: {}", d.id, e.javaClass.simpleName) }
        }
    }

    internal suspend fun process(d: ClDocument) {
        val issuer = repo.findIssuer(d.organizationId, d.issuerId) ?: return
        val signSeed: suspend (String) -> String = { seed -> crypto.signSeed(d.organizationId, d.issuerId, seed) }
        val sender = crypto.senderRut(d.organizationId, d.issuerId, issuer.rut)
        if (d.trackId == null) upload(d, issuer, sender, signSeed) else poll(d, issuer, signSeed)
    }

    private suspend fun upload(d: ClDocument, issuer: ClIssuerInfo, sender: String, signSeed: suspend (String) -> String) {
        val dte = repo.latestArtifact(d.organizationId, d.id, "DTE_XML") ?: return fail(d, "falta el DTE firmado")
        val envio = crypto.signEnvio(d.organizationId, d.issuerId, issuer, String(dte, Charsets.ISO_8859_1), d.type, LocalDateTime.now(clock.withZone(zone)))
        repo.saveArtifact(d.organizationId, d.id, "ENVIO_DTE_XML", envio)
        when (val r = sii.upload(d.environment, envio, sender, issuer.rut, signSeed)) {
            is SiiUpload.Accepted -> { repo.saveArtifact(d.organizationId, d.id, "SII_UPLOAD_RESPONSE", r.raw.toByteArray()); move(d, ClState.SUBMITTED, track = r.trackId, delaySec = 60) }
            is SiiUpload.Rejected -> { repo.saveArtifact(d.organizationId, d.id, "SII_UPLOAD_RESPONSE", r.raw.toByteArray()); move(d, ClState.REJECTED, err = "el SII rechazó la subida", delaySec = null) }
            is SiiUpload.Uncertain -> if (d.attempts + 1 >= maxAttempts) fail(d, "subida incierta tras $maxAttempts intentos: ${r.reason}")
                else move(d, ClState.SUBMISSION_UNCERTAIN, err = r.reason, delaySec = backoff(d.attempts))
        }
    }

    private suspend fun poll(d: ClDocument, issuer: ClIssuerInfo, signSeed: suspend (String) -> String) {
        when (val s = sii.status(d.environment, issuer.rut, d.trackId!!, signSeed)) {
            is SiiStatus.Processing -> move(d, ClState.PROCESSING, delaySec = backoff(d.attempts))
            is SiiStatus.Final -> {
                repo.saveArtifact(d.organizationId, d.id, "SII_STATUS_RESPONSE", s.raw.toByteArray())
                val next = when { !s.accepted -> ClState.REJECTED; s.code == "RPR" -> ClState.ACCEPTED_WITH_ISSUES; else -> ClState.ACCEPTED }
                move(d, next, status = s.code, delaySec = null)
            }
            is SiiStatus.Uncertain -> move(d, d.state, err = s.reason, delaySec = backoff(d.attempts))
        }
    }

    private suspend fun move(d: ClDocument, to: ClState, track: String? = d.trackId, status: String? = d.siiStatus, err: String? = null, delaySec: Long?) {
        val next = d.copy(state = to, trackId = track, siiStatus = status, lastError = err?.take(300), attempts = d.attempts + 1, version = d.version + 1)
        repo.updateDocument(next, d.version, delaySec?.let { Instant.now(clock).plusSeconds(it) })
    }

    private suspend fun fail(d: ClDocument, why: String) = move(d, ClState.FAILED, err = why, delaySec = null)
    private fun backoff(attempts: Int): Long = min(3600L, 30L shl min(attempts, 7))
}
