package org.stuvvion.einvoicing.taxpayer.application

import com.github.benmanes.caffeine.cache.Caffeine
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.contact.domain.EcuadorId
import org.stuvvion.einvoicing.shared.*
import org.stuvvion.einvoicing.taxpayer.domain.Taxpayer
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Fuente de datos del contribuyente. `find` devuelve null si la fuente confirma que no existe y lanza UpstreamUnavailableException si no pudo responder. */
interface TaxpayerRegistryPort {
    val name: String
    suspend fun find(ruc: String): Taxpayer?
}

/**
 * Consulta por RUC o cédula. Valida el número antes de llamar a terceros, prueba las fuentes en orden y cachea (24 h aciertos, 5 min "no existe").
 * Una cédula de 10 dígitos se resuelve como RUC de persona natural (cédula + 001). Límite por organización para no agotar la cuota del proveedor.
 */
@Service
class TaxpayerLookupService(private val ports: List<TaxpayerRegistryPort>, private val perMinute: Int) {
    @org.springframework.beans.factory.annotation.Autowired
    constructor(providers: org.springframework.beans.factory.ObjectProvider<TaxpayerRegistryPort>, props: org.stuvvion.einvoicing.config.EinvoicingProperties) :
        this(providers.orderedStream().toList(), props.taxpayer.perMinute)

    private val log = LoggerFactory.getLogger(javaClass)
    private val hits = Caffeine.newBuilder().maximumSize(50_000).expireAfterWrite(Duration.ofHours(24)).build<String, Taxpayer>()
    private val misses = Caffeine.newBuilder().maximumSize(50_000).expireAfterWrite(Duration.ofMinutes(5)).build<String, Boolean>()
    private val perOrg = Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(1)).build<UUID, AtomicInteger>()

    suspend fun lookup(org: UUID, raw: String): Taxpayer {
        val id = raw.trim()
        val type = EcuadorId.detectType(id) ?: throw ValidationException(listOf("ingrese una cédula (10 dígitos) o un RUC (13 dígitos)"))
        EcuadorId.validate(type, id).takeIf { it.isNotEmpty() }?.let { throw ValidationException(it) }
        if (type == EcuadorId.FINAL_CONSUMER) throw ValidationException(listOf("consumidor final no se consulta"))
        val ruc = if (type == EcuadorId.CEDULA) id + "001" else id
        hits.getIfPresent(ruc)?.let { return it }
        if (misses.getIfPresent(ruc) == true) throw NotFoundException("no consta en el registro de contribuyentes del SRI")
        if (perOrg.get(org) { AtomicInteger() }.incrementAndGet() > perMinute) throw TooManyRequestsException("demasiadas consultas; espere un minuto")
        if (ports.isEmpty()) throw UpstreamUnavailableException("no hay un proveedor de consulta de RUC configurado")
        var unavailable = 0
        for (p in ports) {
            try {
                val t = p.find(ruc)
                if (t != null) { hits.put(ruc, t); return t }
            } catch (e: UpstreamUnavailableException) {
                unavailable++; log.warn("fuente {} no disponible: {}", p.name, e.message)
            }
        }
        if (unavailable == ports.size) throw UpstreamUnavailableException("no se pudo consultar el registro de contribuyentes; ingrese los datos manualmente")
        misses.put(ruc, true)
        throw NotFoundException("no consta en el registro de contribuyentes del SRI")
    }
}
