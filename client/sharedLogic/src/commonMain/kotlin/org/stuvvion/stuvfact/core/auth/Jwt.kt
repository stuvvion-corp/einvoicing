package org.stuvvion.stuvfact.core.auth

import kotlin.io.encoding.Base64
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stuvvion.stuvfact.core.http.ApiJson

/**
 * Reads claims from the access token ONLY for presentation (identity, which menus to show).
 * The signature is not validated here: the backend validates it against Management's JWKS.
 * Customer tokens carry `sub`, `org_id`, `role` and `scope`.
 */
internal fun parseSessionUser(jwt: String): SessionUser? = try {
    val payload = jwt.split('.').getOrNull(1)
    if (payload == null) null else {
        val bytes = Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(payload)
        val obj = ApiJson.parseToJsonElement(bytes.decodeToString()).jsonObject
        fun claim(name: String) = obj[name]?.jsonPrimitive?.contentOrNull
        val sub = claim("sub") ?: "unknown"
        SessionUser(
            userId = sub,
            username = claim("email") ?: claim("preferred_username") ?: sub,
            organizationId = claim("org_id"),
            organizationRole = claim("role"),
            scopes = claim("scope")?.split(' ')?.filter { it.isNotBlank() } ?: emptyList(),
        )
    }
} catch (e: Exception) {
    null
}
