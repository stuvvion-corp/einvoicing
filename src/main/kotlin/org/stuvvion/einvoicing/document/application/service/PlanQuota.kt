package org.stuvvion.einvoicing.document.application.service

import org.springframework.stereotype.Service
import org.stuvvion.einvoicing.document.application.port.output.EntitlementsPort
import org.stuvvion.einvoicing.document.application.port.output.PlanUsagePort
import org.stuvvion.einvoicing.shared.EntitlementDeniedException
import java.time.Clock
import java.time.ZoneId
import java.util.UUID

/**
 * Límites del plan (Management los define, aquí se cumplen). Son topes orientados a la venta, no a la integridad: dos peticiones
 * simultáneas pueden pasarse por una unidad.
 * El cupo mensual cuenta por mes calendario de Ecuador y solo comprobantes de producción: probar en el ambiente del SRI no gasta cupo.
 */
@Service
class PlanQuota(private val entitlements: EntitlementsPort, private val usage: PlanUsagePort, private val clock: Clock) {

    suspend fun requireIssuerSlot(org: UUID) {
        val max = entitlements.limits(org).issuers ?: return
        if (usage.issuers(org) >= max) deny("su plan permite hasta $max emisores")
    }

    suspend fun requireEmissionPointSlot(org: UUID) {
        val max = entitlements.limits(org).emissionPoints ?: return
        if (usage.emissionPoints(org) >= max) deny("su plan permite hasta $max puntos de emisión")
    }

    suspend fun requireDocumentQuota(org: UUID, production: Boolean) {
        if (!production) return
        val max = entitlements.limits(org).monthlyDocuments ?: return
        val monthStart = clock.instant().atZone(ECUADOR).toLocalDate().withDayOfMonth(1).atStartOfDay(ECUADOR).toInstant()
        if (usage.documentsSince(org, monthStart) >= max) deny("su plan permite $max comprobantes al mes y ya los usó")
    }

    private fun deny(message: String): Nothing = throw EntitlementDeniedException(message)

    private companion object { val ECUADOR: ZoneId = ZoneId.of("America/Guayaquil") }
}
