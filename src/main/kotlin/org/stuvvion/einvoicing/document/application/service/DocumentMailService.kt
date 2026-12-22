package org.stuvvion.einvoicing.document.application.service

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
) : DocumentMailer {
    private val log = LoggerFactory.getLogger(javaClass)

    override suspend fun mailAuthorized(org: UUID, documentId: UUID) {
        if (!sender.configured) { log.debug("correo no configurado: se omite el envío doc={}", documentId); return }
        val d = documents.findById(org, documentId) ?: return
        if (d.state != DocumentState.AUTHORIZED) return
        val xml = artifacts.latest(org, documentId, "XML_AUTHORIZED") ?: return
        val to = emails.extract(xml) ?: return
        val key = d.accessKey.value
        val html = "<p>Se adjunta su comprobante electrónico autorizado por el SRI.</p><p>N.º de autorización: ${esc(d.authorizationNumber ?: "-")}<br>Clave de acceso: $key</p>"
        val text = "Se adjunta su comprobante electrónico autorizado por el SRI. N.º de autorización: ${d.authorizationNumber ?: "-"}. Clave de acceso: $key."
        sender.send(to, "Comprobante electrónico ${d.type.name} autorizado", html, text,
            listOf(MailAttachment("$key.xml", xml), rideAttachment(key, xml)), "doc-$documentId-authorized")
    }

    /** PDF con código de barras; si el render PDF falla, el correo no se pierde: se adjunta el RIDE en HTML. */
    private fun rideAttachment(key: String, xml: ByteArray): MailAttachment =
        runCatching { MailAttachment("RIDE-$key.pdf", ride.renderPdf(xml)) }.getOrElse { MailAttachment("RIDE-$key.html", ride.renderHtml(xml)) }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
