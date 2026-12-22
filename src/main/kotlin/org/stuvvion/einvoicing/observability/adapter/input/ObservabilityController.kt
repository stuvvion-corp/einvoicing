package org.stuvvion.einvoicing.observability.adapter.input

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.observability.application.ObservabilityService
import org.stuvvion.einvoicing.observability.domain.Period
import org.stuvvion.einvoicing.observability.domain.StatusRange
import org.stuvvion.einvoicing.shared.Authz

/** `period`: `24h`, `7d` (por defecto) o `30d`. Solo OWNER. */
@RestController
@RequestMapping("/api/v1/observability")
class ObservabilityController(private val service: ObservabilityService) {

    @GetMapping("/overview")
    suspend fun overview(
        @AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) period: String?, @RequestParam(required = false) environment: Int?,
    ) = service.overview(Authz.actor(jwt), Period.of(period), environment)

    @GetMapping("/requests")
    suspend fun requests(
        @AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) period: String?, @RequestParam(required = false) status: String?,
        @RequestParam(required = false) before: Long?, @RequestParam(defaultValue = "50") limit: Int,
    ) = service.requests(Authz.actor(jwt), Period.of(period), StatusRange.of(status), before, limit)

    @GetMapping("/webhook-deliveries")
    suspend fun deliveries(
        @AuthenticationPrincipal jwt: Jwt, @RequestParam(required = false) period: String?, @RequestParam(defaultValue = "false") failed: Boolean,
        @RequestParam(required = false) before: Long?, @RequestParam(defaultValue = "50") limit: Int,
    ) = service.deliveries(Authz.actor(jwt), Period.of(period), failed, before, limit)
}
