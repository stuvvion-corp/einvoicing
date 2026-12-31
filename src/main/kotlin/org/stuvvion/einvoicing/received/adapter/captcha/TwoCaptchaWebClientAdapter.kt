package org.stuvvion.einvoicing.received.adapter.captcha

import org.stuvvion.einvoicing.received.port.CaptchaSolverPort
import kotlinx.coroutines.delay
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.awaitBody
import tools.jackson.databind.JsonNode

@Component
class TwoCaptchaWebClientAdapter(
    webClientBuilder: WebClient.Builder,
    @Value("\${einvoicing.sri.portal.captcha-api-key:}") private val apiKey: String
) : CaptchaSolverPort {

    private val client = webClientBuilder.baseUrl("https://2captcha.com").build()

    override suspend fun solveRecaptchaV2(pageUrl: String, siteKey: String): String {
        require(apiKey.isNotBlank()) { "SRI_CAPTCHA_API_KEY no está configurada" }

        val inRes = client.get()
            .uri { uri ->
                uri.path("/in.php")
                    .queryParam("key", apiKey)
                    .queryParam("method", "userrecaptcha")
                    .queryParam("googlekey", siteKey)
                    .queryParam("pageurl", pageUrl)
                    .queryParam("json", 1)
                    .build()
            }
            .retrieve()
            .awaitBody<JsonNode>()

        if (inRes.path("status").asInt() != 1) {
            error("Error enviando captcha a 2Captcha: $inRes")
        }
        val taskId = inRes.path("request").asText()

        repeat(24) {
            delay(5_000)
            val pollRes = client.get()
                .uri { uri ->
                    uri.path("/res.php")
                        .queryParam("key", apiKey)
                        .queryParam("action", "get")
                        .queryParam("id", taskId)
                        .queryParam("json", 1)
                        .build()
                }
                .retrieve()
                .awaitBody<JsonNode>()

            if (pollRes.path("status").asInt() == 1) {
                return pollRes.path("request").asText()
            }

            val msg = pollRes.path("request").asText()
            if (msg != "CAPCHA_NOT_READY") {
                error("Fallo resolviendo reCAPTCHA: $msg")
            }
        }
        error("Timeout esperando resolución de reCAPTCHA en 2Captcha")
    }
}
