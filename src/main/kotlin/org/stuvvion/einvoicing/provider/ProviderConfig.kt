package org.stuvvion.einvoicing.provider

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.stuvvion.einvoicing.config.EinvoicingProperties

/** Falla el arranque si el RUC del proveedor falta o es inválido: ningún comprobante puede salir sin él (Anexo 26). */
@Configuration
class ProviderConfig {
    @Bean
    fun providerInfo(props: EinvoicingProperties): ProviderInfo = props.provider.let {
        ProviderInfo(it.ruc, it.legalName, it.tradeName, it.address, it.email, it.phone, it.softwareName)
    }
}
