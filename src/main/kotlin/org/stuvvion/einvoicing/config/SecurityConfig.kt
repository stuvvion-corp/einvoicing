package org.stuvvion.einvoicing.config

import org.springframework.context.annotation.Bean
import org.stuvvion.einvoicing.apikey.ApiKeyService
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity
import org.springframework.security.config.web.server.ServerHttpSecurity
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.*
import org.springframework.security.web.server.SecurityWebFilterChain
import java.time.Clock

/**
 * Esta aplicación es SOLO un resource server: valida tokens emitidos por Management (JWKS, RS256).
 * No expone login, registro, refresh ni emite JWT. La web entra por SSO de Management (canje de código -> sesión local, ver session/).
 * Clientes API: Bearer. Web: cookie de sesión HttpOnly. Todo lo demás exige autenticación.
 */
@Configuration
@EnableWebFluxSecurity
class SecurityConfig(private val props: EinvoicingProperties) {

    @Bean
    fun sessionWebFilter(sessions: org.stuvvion.einvoicing.session.application.SessionService) =
        org.stuvvion.einvoicing.session.adapter.input.SessionWebFilter(sessions, props)

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun filterChain(http: ServerHttpSecurity, sessionFilter: org.stuvvion.einvoicing.session.adapter.input.SessionWebFilter): SecurityWebFilterChain = http
        .csrf { it.disable() } // Bearer no necesita CSRF; la sesión por cookie se protege en SessionWebFilter (cabecera propia + SameSite)
        .httpBasic { it.disable() }
        .formLogin { it.disable() }
        .authorizeExchange {
            it.pathMatchers("/actuator/health/**", "/actuator/info").permitAll()
            it.pathMatchers("/actuator/**").denyAll() // prometheus se expone solo por red interna/sidecar, no por la API pública
            it.pathMatchers(HttpMethod.OPTIONS).denyAll()
            it.pathMatchers(HttpMethod.POST, "/api/v1/auth/sso/exchange", "/api/v1/auth/logout", "/api/v1/sri/received-documents/credentials").permitAll()
            it.pathMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/favicon.svg", "/favicon.ico").permitAll()
            it.anyExchange().authenticated()
        }
        .addFilterAfter(sessionFilter, org.springframework.security.config.web.server.SecurityWebFiltersOrder.AUTHENTICATION)
        .oauth2ResourceServer { it.jwt { } }
        .build()

    @Bean
    fun jwtDecoder(
        @org.springframework.beans.factory.annotation.Value("\${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") jwks: String,
        apiKeys: ApiKeyService,
    ): ReactiveJwtDecoder {
        val decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwks).build()
        // Management emite iss como texto plano (p. ej. "stuvvion-management-tenant"), no como URL: el conversor por defecto lo rechaza (500).
        decoder.setClaimSetConverter(
            org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter.withDefaults(
                mapOf("iss" to org.springframework.core.convert.converter.Converter<Any, Any> { it.toString() }),
            ),
        )
        val issuer = OAuth2TokenValidator<Jwt> { jwt ->
            if (jwt.getClaimAsString("iss") in props.security.allowedIssuers) OAuth2TokenValidatorResult.success()
            else OAuth2TokenValidatorResult.failure(OAuth2Error("invalid_token", "issuer no permitido", null))
        }
        val audience = OAuth2TokenValidator<Jwt> { jwt ->
            if (jwt.audience?.contains(props.security.audience) == true) OAuth2TokenValidatorResult.success()
            else OAuth2TokenValidatorResult.failure(OAuth2Error("invalid_token", "audience inválida", null))
        }
        decoder.setJwtValidator(DelegatingOAuth2TokenValidator(JwtValidators.createDefault(), issuer, audience))
        // Las claves de API no son JWT: se resuelven en base de datos.
        return ReactiveJwtDecoder { token -> if (token.startsWith(ApiKeyService.PREFIX)) apiKeys.authenticate(token) else decoder.decode(token) }
    }
}
