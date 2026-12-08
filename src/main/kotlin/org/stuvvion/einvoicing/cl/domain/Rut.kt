package org.stuvvion.einvoicing.cl.domain

/** RUT chileno. Formato canónico: sin puntos, con guion y DV en mayúscula (12345678-5). Módulo 11 verificado. */
object Rut {
    fun normalize(raw: String): String {
        val s = raw.replace(".", "").replace(" ", "").uppercase()
        return if (s.contains('-')) s else if (s.length > 1) s.dropLast(1) + "-" + s.last() else s
    }

    fun dv(body: Long): Char {
        var sum = 0; var mul = 2; var n = body
        while (n > 0) { sum += (n % 10).toInt() * mul; mul = if (mul == 7) 2 else mul + 1; n /= 10 }
        return when (val r = 11 - sum % 11) { 11 -> '0'; 10 -> 'K'; else -> ('0' + r) }
    }

    fun isValid(raw: String): Boolean {
        val s = normalize(raw)
        val m = Regex("^([0-9]{1,8})-([0-9K])$").matchEntire(s) ?: return false
        val body = m.groupValues[1].toLong()
        return body > 0 && dv(body) == m.groupValues[2][0]
    }
}
