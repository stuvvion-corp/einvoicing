package org.stuvvion.einvoicing.document.application.service

import org.stuvvion.einvoicing.shared.ValidationException
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ConflictException
import org.stuvvion.einvoicing.document.domain.model.FiscalDocument
import org.stuvvion.einvoicing.issuer.branding.IssuerBranding
import org.stuvvion.einvoicing.issuer.branding.IssuerBrandingRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.output.*
import org.stuvvion.einvoicing.document.domain.model.DocumentState
import java.util.UUID

/** Envía al comprador el XML autorizado y el RIDE. El correo del comprador sale del propio XML firmado (campoAdicional "Email"). */
@Service
class DocumentMailService(
    private val documents: DocumentRepository,
    private val artifacts: ArtifactRepository,
    private val ride: RideRenderer,
    private val sender: DocumentMailSender,
    private val emails: BuyerEmailExtractor,
    private val brandings: IssuerBrandingRepository,
    private val issuers: IssuerRepository,
    private val clock: java.time.Clock,
) : DocumentMailer {
    private val log = LoggerFactory.getLogger(javaClass)

    override suspend fun mailAuthorized(org: UUID, documentId: UUID) {
        if (!sender.configured) { log.debug("correo no configurado: se omite el envío doc={}", documentId); return }
        val d = documents.findById(org, documentId) ?: return
        if (d.state != DocumentState.AUTHORIZED) return
        val xml = artifacts.latest(org, documentId, "XML_AUTHORIZED") ?: return
        send(d, xml, emails.extract(xml) ?: return, "doc-$documentId-authorized")
    }

    /** Reenvío pedido por una persona, al correo del comprobante o a otro que indique. Repetirlo en el mismo minuto no duplica. */
    override suspend fun resend(org: UUID, documentId: UUID, to: String?) {
        val d = documents.findById(org, documentId) ?: throw NotFoundException("comprobante")
        if (!sender.configured) throw ConflictException("el envío de correo no está configurado en el servidor")
        if (d.state != DocumentState.AUTHORIZED) throw ConflictException("solo se envían comprobantes autorizados")
        val xml = artifacts.latest(org, documentId, "XML_AUTHORIZED") ?: throw ConflictException("el comprobante aún no tiene XML autorizado")
        val recipient = to?.trim()?.takeIf { it.isNotEmpty() } ?: emails.extract(xml)
            ?: throw ValidationException(listOf("el comprobante no tiene correo del comprador: indique uno"))
        send(d, xml, recipient, "doc-$documentId-resend-${clock.millis() / 60_000}-${recipient.lowercase().hashCode()}")
    }

    private suspend fun send(d: FiscalDocument, xml: ByteArray, to: String, idempotencyKey: String) {
        val key = d.accessKey.value
        val branding = brandings.find(d.organizationId, d.issuerId)
        val issuer = issuers.findIssuer(d.organizationId, d.issuerId)
        val name = issuer?.tradeName?.takeIf { it.isNotBlank() } ?: issuer?.legalName
        val by = name?.let { " de ${it}" } ?: ""
        val html = "<p>Se adjunta su comprobante electrónico${esc(by)} autorizado por el SRI.</p><p>N.º de autorización: ${esc(d.authorizationNumber ?: "-")}<br>Clave de acceso: $key</p>"
        val text = "Se adjunta su comprobante electrónico$by autorizado por el SRI. N.º de autorización: ${d.authorizationNumber ?: "-"}. Clave de acceso: $key."
        sender.send(to, "Comprobante electrónico ${d.type.name}$by autorizado", html, text,
            listOf(MailAttachment("$key.xml", xml), rideAttachment(key, xml, branding)), idempotencyKey,
            fromName = name, replyTo = branding?.email)
    }

    /** PDF con código de barras; si el render PDF falla, el correo no se pierde: se adjunta el RIDE en HTML. */
    private fun rideAttachment(key: String, xml: ByteArray, branding: IssuerBranding?): MailAttachment =
        runCatching { MailAttachment("RIDE-$key.pdf", ride.renderPdf(xml, branding)) }.getOrElse { MailAttachment("RIDE-$key.html", ride.renderHtml(xml, branding)) }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
