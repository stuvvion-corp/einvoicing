package org.stuvvion.einvoicing

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class EinvoicingApplication

fun main(args: Array<String>) {
    runApplication<EinvoicingApplication>(*args)
}
