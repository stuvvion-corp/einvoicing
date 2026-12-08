package org.stuvvion.einvoicing.cl.application

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.cl.domain.DteType
import org.stuvvion.einvoicing.cl.domain.Rut
import org.stuvvion.einvoicing.shared.*
import java.time.LocalDate
import java.util.UUID

/**
 * Carga y custodia de CAF. El archivo AUTORIZACION completo y la clave privada se guardan SELLADOS (AES-GCM, AAD org|emisor);
 * nunca se devuelven por API ni se registran. Se rechaza un CAF de otro RUT, de tipo desconocido o con rango solapado.
 * NO se verifica la firma FRMA del SII sobre el CAF (requiere la clave pública del SII): POR VALIDAR.
 */
@Service
@ConditionalOnProperty("einvoicing.chile.enabled", havingValue = "true")
class ClCafService(private val repo: ClRepository, private val crypto: ClCryptoPort) : UploadCafUseCase {
    private val log = LoggerFactory.getLogger(javaClass)

    override suspend fun upload(ctx: RequestContext, issuerId: UUID, fileBytes: ByteArray): CafSummary {
        if (fileBytes.size > 64 * 1024) throw ValidationException(listOf("el archivo CAF excede 64 KB"))
        val issuer = repo.findIssuer(ctx.organizationId, issuerId) ?: throw NotFoundException("emisor chileno no encontrado")
        val caf = crypto.parseCaf(fileBytes)
        if (Rut.normalize(caf.rutEmisor) != Rut.normalize(issuer.rut)) throw ValidationException(listOf("el CAF pertenece a otro RUT"))
        if (DteType.of(caf.tipoDte) == null) throw ValidationException(listOf("tipo de DTE ${caf.tipoDte} no soportado"))
        if (repo.cafOverlaps(issuerId, caf.tipoDte, issuer.environment, caf.desde, caf.hasta)) throw ConflictException("el rango de folios se solapa con un CAF ya cargado")
        val authorized = runCatching { LocalDate.parse(caf.fechaAutorizacion) }.getOrElse { throw ValidationException(listOf("fecha de autorización del CAF inválida")) }
        val id = repo.insertCaf(ctx.organizationId, issuerId, caf.tipoDte, caf.desde, caf.hasta, authorized, issuer.environment,
            crypto.seal(fileBytes, ctx.organizationId, issuerId), crypto.seal(caf.privateKeyEncoded, ctx.organizationId, issuerId))
        log.info("CAF cargado id={} tipo={} rango={}-{}", id, caf.tipoDte, caf.desde, caf.hasta)
        return CafSummary(id, caf.tipoDte, caf.desde, caf.hasta, caf.desde, issuer.environment, true)
    }

    /** Folios disponibles por CAF; se usa para alertar bajo stock (docs/15). */
    override suspend fun stock(ctx: RequestContext, issuerId: UUID): List<CafSummary> = repo.listCafs(ctx.organizationId, issuerId)
}
