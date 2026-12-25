package org.stuvvion.einvoicing.issuer.branding

import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size
import java.util.Base64
import java.util.UUID
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.einvoicing.shared.Authz
import org.stuvvion.einvoicing.shared.NotFoundException
import org.stuvvion.einvoicing.shared.ValidationException

/** `logo`: base64; ausente = conservar el actual, cadena vacía = quitarlo. */
data class BrandingRequest(
    @field:Email @field:Size(max = 254) val email: String? = null,
    @field:Size(max = 40) val phone: String? = null,
    @field:Size(max = 200) val website: String? = null,
    @field:Size(max = 210_000) val logo: String? = null,
)

data class BrandingResponse(val email: String?, val phone: String?, val website: String?, val logo: String?, val logoType: String?)

@RestController
@RequestMapping("/api/v1/issuers/{id}/branding")
class IssuerBrandingController(private val branding: IssuerBrandingRepository) {

    @GetMapping
    suspend fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID): BrandingResponse =
        response(branding.find(Authz.actor(jwt).organizationId, id))

    @PutMapping
    suspend fun put(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID, @Valid @RequestBody body: BrandingRequest): BrandingResponse {
        val actor = Authz.actor(jwt)
        Authz.requireOwner(actor)
        val current = branding.find(actor.organizationId, id)
        val bytes = when {
            body.logo == null -> current?.logo
            body.logo.isBlank() -> null
            else -> runCatching { Base64.getDecoder().decode(body.logo) }.getOrElse { throw ValidationException(listOf("logo: base64 inválido")) }
        }
        val type = when {
            bytes == null -> null
            body.logo == null -> current?.logoType
            else -> IssuerBranding.logoType(bytes)
        }
        fun clean(v: String?) = v?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
        val next = IssuerBranding(bytes, type, clean(body.email), clean(body.phone), clean(body.website))
        if (!branding.save(actor.organizationId, id, next)) throw NotFoundException("emisor")
        return response(next)
    }

    private fun response(b: IssuerBranding?) =
        BrandingResponse(b?.email, b?.phone, b?.website, b?.logo?.let { Base64.getEncoder().encodeToString(it) }, b?.logoType)
}
