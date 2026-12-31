package org.stuvvion.einvoicing.received.adapter.sri

import org.stuvvion.einvoicing.received.port.SoapAuthorizationResult
import org.stuvvion.einvoicing.received.port.SriSoapAuthorizationPort
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.awaitBody
import org.w3c.dom.Document
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

@Component
class SriSoapWebClientAdapter(
    webClientBuilder: WebClient.Builder,
    @Value("\${einvoicing.sri.autorizacion-prod}")
    private val wsUrl: String
) : SriSoapAuthorizationPort {

    private val client = webClientBuilder.build()

    override suspend fun fetchAuthorizedXml(accessKey: String): SoapAuthorizationResult {
        val envelope = """
            <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:ec="http://ec.gob.sri.ws.autorizacion">
               <soapenv:Header/>
               <soapenv:Body>
                  <ec:autorizacionComprobante>
                     <claveAccesoComprobante>$accessKey</claveAccesoComprobante>
                  </ec:autorizacionComprobante>
               </soapenv:Body>
            </soapenv:Envelope>
        """.trimIndent()

        return runCatching {
            val rawSoap = client.post()
                .uri(wsUrl)
                .contentType(MediaType.TEXT_XML)
                .bodyValue(envelope)
                .retrieve()
                .awaitBody<String>()

            val doc = parseSafeXml(rawSoap)
            val estado = doc.tagText("estado")

            if (!"AUTORIZADO".equals(estado, ignoreCase = true)) {
                return SoapAuthorizationResult(
                    authorized = false,
                    errorReason = "Estado SRI no autorizado: ${estado ?: "SIN_RESPUESTA"}"
                )
            }

            val cleanXml = doc.tagText("comprobante")?.trim()
            if (cleanXml.isNullOrBlank()) {
                return SoapAuthorizationResult(
                    authorized = false,
                    errorReason = "Etiqueta <comprobante> vacía en respuesta SOAP"
                )
            }

            SoapAuthorizationResult(
                authorized = true,
                authorizationNumber = doc.tagText("numeroAutorizacion"),
                authorizationDate = doc.tagText("fechaAutorizacion"),
                cleanXml = cleanXml,
                errorReason = null
            )
        }.getOrElse { ex ->
            SoapAuthorizationResult(
                authorized = false,
                errorReason = "Error SOAP: ${ex.message}"
            )
        }
    }

    private fun parseSafeXml(xml: String): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        return factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
    }

    private fun Document.tagText(tag: String): String? =
        getElementsByTagName(tag).takeIf { it.length > 0 }?.item(0)?.textContent
}
