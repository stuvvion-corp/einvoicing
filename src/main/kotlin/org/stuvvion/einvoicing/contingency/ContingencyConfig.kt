package org.stuvvion.einvoicing.contingency

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.stuvvion.einvoicing.config.EinvoicingProperties
import java.time.Clock
import java.time.Duration

@Configuration
class ContingencyConfig {
    @Bean
    fun contingencyMonitor(clock: Clock, props: EinvoicingProperties) = ContingencyMonitor(
        clock, props.contingency.failureThreshold, Duration.ofSeconds(props.contingency.probeIntervalSeconds),
    )
}
