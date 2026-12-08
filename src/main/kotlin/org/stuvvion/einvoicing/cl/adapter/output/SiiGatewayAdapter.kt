package org.stuvvion.einvoicing.cl.adapter.output

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.http.MediaType
import org.springframework.http.client.MultipartBodyBuilder
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.einvoicing.cl.application.*
import org.stuvvion.einvoicing.config.EinvoicingProperties
import java.time.Duration

/**
 * Cliente SII: semilla → token (firma XMLDSig de la semilla) → subida multipart a DTEUpload → QueryEstUp.
 * POR VALIDAR en maullin: nombres exactos de campos, cabeceras y formato de la respuesta (el SII no era accesible aquí).
 * El token se obtiene por operación y no se cachea ni se registra.
 */
@Component
class SiiGatewayAdapter(private val props: EinvoicingProperties, builder: WebClient.Builder) : SiiGateway {
    private val client = builder.build()
    private val timeout = Duration.ofSeconds(60)
    private fun host(env: Int) = if (env == 2) props.chile.hostProd else props.chile.hostTest

    private suspend fun token(env: Int, signSeed: suspend (String) -> String): String {
        val seedResp = client.get().uri(host(env) + props.chile.seedPath).retrieve().bodyToMono(String::class.java).timeout(timeout).awaitSingle()
        val seed = Regex("<SEMILLA>\\s*([0-9]+)\\s*</SEMILLA>").find(seedResp.replace("&lt;", "<").replace("&gt;", ">"))?.groupValues?.get(1)
            ?: error("respuesta de semilla no reconocida")
        val signed = signSeed(seed)
        val tokResp = client.post().uri(host(env) + props.chile.tokenPath).contentType(MediaType.TEXT_XML).bodyValue(signed)
            .retrieve().bodyToMono(String::class.java).timeout(timeout).awaitSingle()
        return Regex("<TOKEN>\\s*([A-Za-z0-9]+)\\s*</TOKEN>").find(tokResp.replace("&lt;", "<").replace("&gt;", ">"))?.groupValues?.get(1)
            ?: error("respuesta de token no reconocida")
    }

    override suspend fun upload(environment: Int, envioDteXml: ByteArray, rutSender: String, rutCompany: String, tokenXmlSigner: suspend (String) -> String): SiiUpload = try {
        val tk = token(environment, tokenXmlSigner)
        val (sn, sd) = rutSender.split("-"); val (cn, cd) = rutCompany.split("-")
        val mb = MultipartBodyBuilder().apply {
            part("rutSender", sn); part("dvSender", sd); part("rutCompany", cn); part("dvCompany", cd)
            part("archivo", envioDteXml).filename("envio.xml").contentType(MediaType.TEXT_XML)
        }
        val resp = client.post().uri(host(environment) + props.chile.uploadPath).header("Cookie", "TOKEN=$tk")
            .header("User-Agent", "Mozilla/4.0 (compatible; PROG 1.0; STUVVION)")
            .body(BodyInserters.fromMultipartData(mb.build())).retrieve().bodyToMono(String::class.java).timeout(timeout).awaitSingle()
        val track = Regex("<TRACKID>\\s*([0-9]+)\\s*</TRACKID>").find(resp)?.groupValues?.get(1)
        if (track != null && Regex("<STATUS>\\s*0\\s*</STATUS>").containsMatchIn(resp)) SiiUpload.Accepted(track, resp) else SiiUpload.Rejected(resp)
    } catch (e: Exception) { SiiUpload.Uncertain(e.javaClass.simpleName) }

    override suspend fun status(environment: Int, rutCompany: String, trackId: String, tokenXmlSigner: suspend (String) -> String): SiiStatus = try {
        val tk = token(environment, tokenXmlSigner)
        val (cn, cd) = rutCompany.split("-")
        val resp = client.get().uri("${host(environment)}${props.chile.statusPath}?RutConsultante=$cn&DvConsultante=$cd&RutCompania=$cn&DvCompania=$cd&TrackId=$trackId&Token=$tk")
            .retrieve().bodyToMono(String::class.java).timeout(timeout).awaitSingle()
        val code = Regex("<ESTADO>\\s*([A-Z0-9]+)\\s*</ESTADO>").find(resp.replace("&lt;", "<").replace("&gt;", ">"))?.groupValues?.get(1)
        when (code) {
            null -> SiiStatus.Uncertain("respuesta no reconocida")
            "EPR", "SOK", "CRT" -> SiiStatus.Processing(resp)
            "DOK", "RPR" -> SiiStatus.Final(code, true, resp) // RPR = aceptado con reparos (no es rechazo)
            else -> SiiStatus.Final(code, false, resp) // códigos exactos de aceptación/rechazo POR VALIDAR
        }
    } catch (e: Exception) { SiiStatus.Uncertain(e.javaClass.simpleName) }
}
