package org.stuvvion.einvoicing.document.adapter.output.sri

import io.netty.channel.ChannelOption
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.http.client.reactive.ReactorClientHttpConnector
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.document.application.port.output.*
import org.stuvvion.einvoicing.document.domain.model.AccessKey
import org.stuvvion.einvoicing.document.domain.model.SriEnvironment
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import reactor.netty.http.client.HttpClient
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Cliente SOAP de los WS offline del SRI (RecepcionComprobantesOffline / AutorizacionComprobantesOffline).
 * ESTADO: escrito, NO compilado, NO probado contra celcer. Los namespaces SOAP marcados abajo están POR VALIDAR
 * contra el WSDL real (la sesión de generación no pudo descargarlo). Regla: cualquier fallo de transporte,
 * 5xx, SOAP Fault o respuesta ilegible produce `Uncertain`, jamás un rechazo.
 */
@Component
class SriGatewayAdapter(private val props: EinvoicingProperties) : SriGateway {

    private val log = LoggerFactory.getLogger(javaClass)
    private val limiter = Semaphore(props.sri.maxConcurrentCalls)

    private val client: WebClient = WebClient.builder()
        .clientConnector(
            ReactorClientHttpConnector(
                HttpClient.create()
                    .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, props.sri.connectTimeoutMs)
                    .responseTimeout(Duration.ofMillis(props.sri.readTimeoutMs.toLong()))
            )
        )
        .codecs { it.defaultCodecs().maxInMemorySize(5 * 1024 * 1024) }
        .build()

    // POR VALIDAR contra el WSDL oficial:
    private val nsRecepcion = "http://ec.gob.sri.ws.recepcion"
    private val nsAutorizacion = "http://ec.gob.sri.ws.autorizacion"

    override suspend fun receive(env: SriEnvironment, signedXml: ByteArray): SriReception {
        val b64 = Base64.getEncoder().encodeToString(signedXml)
        val envelope = soap("ec", nsRecepcion, "validarComprobante", "<xml>$b64</xml>")
        val body = post(url(env, true), envelope) ?: return SriReception.Uncertain("transporte: sin respuesta")
        return try {
            val doc = parse(body)
            val estado = text(doc, "estado")?.trim()?.uppercase()
            when (estado) {
                "RECIBIDA" -> SriReception.Received
                "DEVUELTA" -> SriReception.Returned(messages(doc))
                else -> SriReception.Uncertain("respuesta de recepción no reconocida")
            }
        } catch (e: Exception) {
            SriReception.Uncertain("respuesta ilegible: ${e.javaClass.simpleName}")
        }
    }

    override suspend fun authorize(env: SriEnvironment, accessKey: AccessKey): SriAuthorization {
        val envelope = soap("ec", nsAutorizacion, "autorizacionComprobante", "<claveAccesoComprobante>${accessKey.value}</claveAccesoComprobante>")
        val body = post(url(env, false), envelope) ?: return SriAuthorization.Uncertain("transporte: sin respuesta")
        return try {
            val doc = parse(body)
            val count = text(doc, "numeroComprobantes")?.trim()?.toIntOrNull()
            val auth = first(doc, "autorizacion")
            if (auth == null || count == 0) return SriAuthorization.NotFound
            val estado = text(auth, "estado")?.trim()?.uppercase() ?: return SriAuthorization.Uncertain("autorización sin estado")
            when {
                estado == "AUTORIZADO" -> {
                    val number = text(auth, "numeroAutorizacion")?.trim() ?: return SriAuthorization.Uncertain("autorizado sin número")
                    val at = text(auth, "fechaAutorizacion")?.trim()?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } ?: Instant.now()
                    // Se conserva el XML de autorización tal como lo devuelve el SRI (comprobante + autorización).
                    SriAuthorization.Authorized(number, at, rebuildAuthorized(auth))
                }
                estado.contains("NO AUTORIZADO") -> SriAuthorization.NotAuthorized(messages(auth))
                estado.contains("PROCESO") || estado == "PPR" -> SriAuthorization.InProcess
                else -> SriAuthorization.Uncertain("estado de autorización desconocido")
            }
        } catch (e: Exception) {
            log.warn("respuesta de autorización ilegible: {}", e.javaClass.simpleName)
            SriAuthorization.Uncertain("respuesta ilegible: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun post(url: String, envelope: String): ByteArray? = limiter.withPermit {
        try {
            client.post().uri(url)
                .contentType(MediaType.TEXT_XML)
                .header("SOAPAction", "")
                .bodyValue(envelope)
                .exchangeToMono { r ->
                    // 5xx o cualquier no-2xx: el SRI devuelve a veces 500 con SOAP Fault -> incierto.
                    if (r.statusCode().is2xxSuccessful) r.bodyToMono(ByteArray::class.java) else {
                        log.warn("SRI respondió HTTP {}", r.statusCode().value())
                        r.releaseBody().then(reactor.core.publisher.Mono.empty())
                    }
                }
                .awaitSingleOrNull()
        } catch (e: Exception) {
            log.warn("llamada SRI fallida: {} causa={}", e.javaClass.simpleName, generateSequence<Throwable>(e) { it.cause }.last().toString()) // sin cuerpo ni XML en logs
            null
        }
    }

    private fun url(env: SriEnvironment, reception: Boolean) = when (env) {
        SriEnvironment.TEST -> if (reception) props.sri.recepcionTest else props.sri.autorizacionTest
        SriEnvironment.PRODUCTION -> if (reception) props.sri.recepcionProd else props.sri.autorizacionProd
    }

    private fun soap(prefix: String, ns: String, op: String, inner: String) =
        """<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:$prefix="$ns"><soapenv:Header/><soapenv:Body><$prefix:$op>$inner</$prefix:$op></soapenv:Body></soapenv:Envelope>"""

    private fun parse(bytes: ByteArray): Document {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        return f.newDocumentBuilder().parse(InputSource(StringReader(decode(bytes))))
    }

    /** El SRI puede responder en ISO-8859-1 sin declararlo; el parser asumiría UTF-8 y rechazaría tildes y eñes. */
    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        String(bytes, charset("windows-1252"))
    }

    private fun first(node: org.w3c.dom.Node, local: String): Element? {
        val list = (node as? Document)?.getElementsByTagNameNS("*", local) ?: (node as Element).getElementsByTagNameNS("*", local)
        return if (list.length > 0) list.item(0) as Element else null
    }

    private fun text(node: org.w3c.dom.Node, local: String) = first(node, local)?.textContent

    private fun messages(node: org.w3c.dom.Node): List<SriMessage> {
        val list = (node as? Document)?.getElementsByTagNameNS("*", "mensaje") ?: (node as Element).getElementsByTagNameNS("*", "mensaje")
        return (0 until list.length).map { i ->
            val e = list.item(i) as Element
            SriMessage(text(e, "identificador"), text(e, "mensaje"), text(e, "informacionAdicional"), text(e, "tipo"))
        }.filter { it.id != null || it.message != null }
    }

    /** Reconstruye <autorizacion> con estado, número, fecha y el comprobante firmado, para conservar la evidencia. */
    private fun rebuildAuthorized(auth: Element): ByteArray {
        val tf = javax.xml.transform.TransformerFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "")
        }
        val out = java.io.ByteArrayOutputStream()
        tf.newTransformer().apply { setOutputProperty(javax.xml.transform.OutputKeys.ENCODING, "UTF-8") }
            .transform(javax.xml.transform.dom.DOMSource(auth), javax.xml.transform.stream.StreamResult(out))
        return out.toByteArray()
    }
}
