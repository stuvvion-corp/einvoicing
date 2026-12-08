package org.stuvvion.einvoicing.taxpayer.adapter.output

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.shared.UpstreamUnavailableException
import org.stuvvion.einvoicing.taxpayer.application.TaxpayerRegistryPort
import org.stuvvion.einvoicing.taxpayer.domain.Taxpayer
import tools.jackson.databind.JsonNode
import java.time.Duration

/**
 * Taxo (docs.taxo.ws): GET {base}/taxpayer/{ruc}/registry con cabecera x-api-key. Respuesta {status:"success", data:{...}}.
 * Activo solo si `einvoicing.taxpayer.taxo.api-key` está configurada. Documentado, NO probado contra el servicio real (sin red en el entorno de desarrollo).
 */
@Component
@Order(1)
@ConditionalOnExpression("'\${einvoicing.taxpayer.taxo.api-key:}' != ''")
class TaxoRegistryAdapter(props: EinvoicingProperties) : TaxpayerRegistryPort {
    override val name = "taxo"
    private val cfg = props.taxpayer.taxo
    private val http = WebClient.builder().baseUrl(cfg.baseUrl).defaultHeader("x-api-key", cfg.apiKey).build()

    override suspend fun find(ruc: String): Taxpayer? = try {
        val node = http.get().uri("/taxpayer/{ruc}/registry", ruc).retrieve().bodyToMono(JsonNode::class.java)
            .timeout(Duration.ofMillis(cfg.timeoutMs)).awaitSingleOrNull()
        val data = node?.path("data")?.takeIf { it.isObject }
        if (data == null) null else RegistryJson.taxpayer(data, ruc, RegistryJson.establishments(data.path("establishment")), name)
    } catch (e: WebClientResponseException) {
        if (e.statusCode == HttpStatus.NOT_FOUND) null else throw UpstreamUnavailableException("taxo respondió ${e.statusCode.value()}")
    } catch (e: Exception) {
        throw UpstreamUnavailableException("taxo no respondió (${e.javaClass.simpleName})")
    }
}
