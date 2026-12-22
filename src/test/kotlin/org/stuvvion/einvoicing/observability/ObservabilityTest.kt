package org.stuvvion.einvoicing.observability

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.stuvvion.einvoicing.observability.application.ObservabilityRepository
import org.stuvvion.einvoicing.observability.application.ObservabilityService
import org.stuvvion.einvoicing.observability.domain.DocumentTotals
import org.stuvvion.einvoicing.observability.domain.Period
import org.stuvvion.einvoicing.observability.domain.StatusRange
import org.stuvvion.einvoicing.shared.Actor
import org.stuvvion.einvoicing.shared.ForbiddenException
import org.stuvvion.einvoicing.shared.ValidationException
import java.lang.reflect.Proxy
import java.time.Clock
import java.util.UUID

class ObservabilityTest {

    @Test fun `la tasa de autorizacion solo cuenta los comprobantes con respuesta del SRI`() {
        assertEquals("66.7", DocumentTotals(total = 10, authorized = 2, rejected = 1, failed = 0, inProgress = 7).authorizationRate.toString())
        assertNull(DocumentTotals(total = 3, authorized = 0, rejected = 0, failed = 0, inProgress = 3).authorizationRate)
    }

    @Test fun `periodo y estado invalidos se rechazan`() {
        assertEquals(Period.WEEK, Period.of(null))
        assertEquals(StatusRange(500, 599), StatusRange.of("5xx"))
        assertEquals(StatusRange(404, 404), StatusRange.of("404"))
        listOf("9xx", "abc", "42").forEach { assertThrows(ValidationException::class.java, { StatusRange.of(it) }, it) }
        assertThrows(ValidationException::class.java) { Period.of("1y") }
    }

    @Test fun `un MEMBER no consulta la observabilidad`() {
        val repo = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ObservabilityRepository::class.java)) { _, _, _ -> error("no debe consultar") } as ObservabilityRepository
        val service = ObservabilityService(repo, Clock.systemUTC())
        val member = Actor(UUID.randomUUID(), "u", "MEMBER", null)
        assertThrows(ForbiddenException::class.java) { runBlocking { service.overview(member, Period.DAY, null) } }
        assertThrows(ForbiddenException::class.java) { runBlocking { service.deliveries(member, Period.DAY, false, null, 10) } }
    }
}
