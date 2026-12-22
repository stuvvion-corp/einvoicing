package org.stuvvion.einvoicing.webhook

import org.stuvvion.einvoicing.shared.ValidationException
import java.net.InetAddress
import java.net.URI
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Firma `t=<epoch>,v1=<hex HMAC-SHA256(secret, "<t>.<body>")>`: el receptor verifica y rechaza `t` antiguo (anti-replay). */
object WebhookSigner {
    fun sign(secret: ByteArray, epochSeconds: Long, body: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        mac.update("$epochSeconds.".toByteArray(Charsets.UTF_8))
        val hex = mac.doFinal(body).joinToString("") { "%02x".format(it) }
        return "t=$epochSeconds,v1=$hex"
    }
}

/** Mitigación SSRF: solo https, sin credenciales en la URL y sin destinos internos (ni por literal ni por DNS). */
object WebhookUrlPolicy {
    fun validateSyntax(raw: String): URI {
        val u = runCatching { URI(raw.trim()) }.getOrNull() ?: throw ValidationException(listOf("URL de webhook inválida"))
        val host = u.host
        if (u.scheme != "https" || host.isNullOrBlank() || u.userInfo != null || raw.length > 500)
            throw ValidationException(listOf("el webhook debe ser https://host/ruta, sin credenciales en la URL"))
        if (u.port != -1 && u.port != 443) throw ValidationException(listOf("el webhook solo admite el puerto 443"))
        if (host.equals("localhost", true) || host.endsWith(".local", true) || host.endsWith(".internal", true))
            throw ValidationException(listOf("destino de webhook no permitido"))
        return u
    }

    fun isForbidden(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        val b = a.address
        if (b.size == 4) { val x = b[0].toInt() and 0xff; val y = b[1].toInt() and 0xff; return x == 0 || (x == 100 && y in 64..127) || x >= 240 }
        return (b[0].toInt() and 0xfe) == 0xfc // fc00::/7
    }

    /** Resuelve y exige que TODAS las direcciones sean públicas. Bloqueante: llamar en un dispatcher de IO. */
    fun requirePublic(u: URI) {
        val all = runCatching { InetAddress.getAllByName(u.host) }.getOrNull() ?: throw ValidationException(listOf("el host del webhook no resuelve"))
        if (all.any(::isForbidden)) throw ValidationException(listOf("destino de webhook no permitido"))
    }
}
