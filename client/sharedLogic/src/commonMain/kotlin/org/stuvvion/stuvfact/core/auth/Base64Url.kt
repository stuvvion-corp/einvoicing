package org.stuvvion.stuvfact.core.auth

import kotlin.io.encoding.Base64

/** URL-safe Base64 without padding (used for correlation ids). */
internal fun b64url(bytes: ByteArray): String =
    Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
