package org.stuvvion.einvoicing.received.adapter.job

import org.stuvvion.einvoicing.received.service.ReceivedSyncService
import kotlinx.coroutines.runBlocking
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.ZoneId

@Component
class ReceivedDocumentsScheduler(
    private val syncService: ReceivedSyncService
) {
    private val ecuadorZone = ZoneId.of("America/Guayaquil")

    // JOB 1: Recolecta claves de acceso del portal SRI cada 2 horas para todas las organizaciones activas
    @Scheduled(cron = "0 0 */2 * * *", zone = "America/Guayaquil")
    fun runPortalKeyCollector() = runBlocking {
        val today = LocalDate.now(ecuadorZone)
        syncService.collectKeysForAllActiveOrgs(
            year = today.year.toString(),
            month = today.monthValue.toString(),
            day = today.dayOfMonth.toString()
        )
    }

    // JOB 2: Descarga los XML pendientes vía SOAP del SRI cada minuto
    @Scheduled(fixedDelay = 60_000)
    fun runSoapXmlDownloader() = runBlocking {
        syncService.processPendingBatch()
    }
}
