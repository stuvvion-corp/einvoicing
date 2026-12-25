package org.stuvvion.einvoicing.document.adapter.output.mail

import kotlinx.coroutines.reactive.awaitFirstOrNull
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.application.port.output.DocumentMailSender
import org.stuvvion.einvoicing.document.application.port.output.MailAttachment
import java.util.Base64

/** API de Resend (`POST /emails`: attachments[{filename, content base64}], cabecera Idempotency-Key; 40 MB máx.). No registra cuerpo ni destinatario. */
@Component
class ResendDocumentMailSender(private val props: EinvoicingProperties) : DocumentMailSender {
    private val log = LoggerFactory.getLogger(javaClass)
    private val http = WebClient.builder().baseUrl(props.mail.apiUrl).build()
    override val configured get() = props.mail.resendApiKey.isNotBlank() && props.mail.from.isNotBlank()

    override suspend fun send(
        to: String, subject: String, html: String, text: String, attachments: List<MailAttachment>, idempotencyKey: String,
        fromName: String?, replyTo: String?,
    ) {
        require(!to.contains('\r') && !to.contains('\n')) { "destinatario inválido" }
        val body = mapOf(
            "from" to sender(fromName), "to" to listOf(to), "subject" to subject, "html" to html, "text" to text,
            "attachments" to attachments.map { mapOf("filename" to it.filename, "content" to Base64.getEncoder().encodeToString(it.content)) },
        )
        val payload = if (replyTo == null) body else body + ("reply_to" to replyTo)
        try {
            http.post().uri("/emails").headers { it.setBearerAuth(props.mail.resendApiKey); it.set("Idempotency-Key", idempotencyKey.take(256)) }
                .bodyValue(payload).retrieve().toBodilessEntity().awaitFirstOrNull()
        } catch (e: Exception) {
            log.warn("fallo el envío del comprobante por correo: {}", e.javaClass.simpleName)
            throw IllegalStateException("no se pudo enviar el correo")
        }
    }

    /** La dirección es siempre la de la plataforma (dominio verificado); solo el nombre visible es el del emisor. */
    private fun sender(name: String?): String {
        val clean = name?.filter { it !in "<>\"\r\n,;" }?.trim()?.take(80)
        if (clean.isNullOrEmpty()) return props.mail.from
        val address = props.mail.from.substringAfter('<').substringBefore('>').trim()
        return "$clean <$address>"
    }
}
