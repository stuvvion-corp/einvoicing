package org.stuvvion.einvoicing.taxpayer.adapter.output

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.einvoicing.config.EinvoicingProperties
import org.stuvvion.einvoicing.shared.UpstreamUnavailableException
import org.stuvvion.einvoicing.taxpayer.application.TaxpayerRegistryPort
import org.stuvvion.einvoicing.taxpayer.domain.Taxpayer
import tools.jackson.databind.JsonNode
import java.time.Duration

/**
 * Catastro público del SRI (srienlinea.sri.gob.ec). Sin clave. SIN documentación oficial: los nombres de ruta y campos se
 * tomaron del uso público del servicio y NO se pudieron probar desde el entorno de desarrollo (sin salida de red): verificar con
 * un RUC conocido desde el servidor. Se apaga con `einvoicing.taxpayer.sri.enabled=false`.
 */
@Component
@Order(2)
@ConditionalOnProperty("einvoicing.taxpayer.sri.enabled", havingValue = "true")
class SriCatastroAdapter(props: EinvoicingProperties) : TaxpayerRegistryPort {
    override val name = "sri-catastro"
    private val cfg = props.taxpayer.sri
    private val http = WebClient.builder().baseUrl(cfg.baseUrl).build()
    private val base = "/sri-catastro-sujeto-servicio-internet/rest"

    override suspend fun find(ruc: String): Taxpayer? = try {
        val timeout = Duration.ofMillis(cfg.timeoutMs)
        val list = http.get().uri("$base/ConsolidadoContribuyente/obtenerPorNumerosRuc?&ruc={r}", ruc).retrieve()
            .bodyToMono(JsonNode::class.java).timeout(timeout).awaitSingleOrNull()
        val root = list?.takeIf { it.isArray && it.size() > 0 }?.get(0)
        if (root == null) null else {
            // El nombre de esta ruta varía entre las referencias públicas: se prueban ambos. Sin establecimientos se devuelve el resto.
            val est = listOf("consultarPorNumeroRuc", "consultaPorNumeroRuc").firstNotNullOfOrNull { op ->
                runCatching {
                    http.get().uri("$base/Establecimiento/$op?numeroRuc={r}", ruc).retrieve()
                        .bodyToMono(JsonNode::class.java).timeout(timeout).awaitSingleOrNull()
                }.getOrNull()
            }
            RegistryJson.taxpayer(root, ruc, RegistryJson.establishments(est), name)
        }
    } catch (e: Exception) {
        throw UpstreamUnavailableException("catastro SRI no respondió (${e.javaClass.simpleName})")
    }
}
