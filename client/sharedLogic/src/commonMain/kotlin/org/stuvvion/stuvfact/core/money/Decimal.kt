package org.stuvvion.stuvfact.core.money

/**
 * Decimal exacto mínimo (Kotlin común no tiene BigDecimal): magnitud en base 10 000, signo y escala.
 * Solo cubre lo que necesita la vista previa de totales (suma, resta, producto y redondeo HALF_UP),
 * con la misma semántica que `java.math.BigDecimal` del backend.
 */
class Decimal private constructor(private val mag: IntArray, val negative: Boolean, val scale: Int) : Comparable<Decimal> {

    val isZero: Boolean get() = mag.all { it == 0 }
    val signum: Int get() = if (isZero) 0 else if (negative) -1 else 1

    operator fun plus(o: Decimal): Decimal {
        val s = maxOf(scale, o.scale)
        val a = upscale(s); val b = o.upscale(s)
        return if (a.negative == b.negative) of(add(a.mag, b.mag), a.negative, s)
        else when (cmp(a.mag, b.mag)) {
            0 -> ZERO.upscale(s)
            1 -> of(sub(a.mag, b.mag), a.negative, s)
            else -> of(sub(b.mag, a.mag), b.negative, s)
        }
    }

    operator fun minus(o: Decimal): Decimal = this + o.negate()

    operator fun times(o: Decimal): Decimal = of(mul(mag, o.mag), negative != o.negative, scale + o.scale)

    fun negate(): Decimal = of(mag, !negative, scale)

    /** Divide entre 10^n sin pérdida (sube la escala). */
    fun movePointLeft(n: Int): Decimal = of(mag, negative, scale + n)

    /** Redondeo HALF_UP (alejándose de cero en el empate), igual que BigDecimal.setScale(n, HALF_UP). */
    fun setScale(n: Int): Decimal {
        if (n >= scale) return upscale(n)
        val digits = digits()
        val cut = scale - n
        val keep = if (digits.length > cut) digits.substring(0, digits.length - cut) else "0"
        val first = if (digits.length >= cut) digits[digits.length - cut] else '0'
        var result = parseMag(keep)
        if (first >= '5') result = add(result, intArrayOf(1))
        return of(result, negative, n)
    }

    override fun compareTo(other: Decimal): Int = (this - other).signum

    override fun equals(other: Any?): Boolean = other is Decimal && compareTo(other) == 0
    override fun hashCode(): Int = setScale(6).toString().hashCode()

    /** Representación plana, como BigDecimal.toPlainString(). */
    override fun toString(): String {
        val d = digits().padStart(scale + 1, '0')
        val body = if (scale == 0) d else d.substring(0, d.length - scale) + "." + d.substring(d.length - scale)
        return if (negative && !isZero) "-$body" else body
    }

    private fun upscale(s: Int): Decimal = if (s == scale) this else of(mul(mag, parseMag("1" + "0".repeat(s - scale))), negative, s)

    private fun digits(): String {
        val sb = StringBuilder()
        var started = false
        for (i in mag.indices.reversed()) {
            val v = mag[i]
            if (!started) { if (v == 0 && i > 0) continue; sb.append(v); started = true } else sb.append(v.toString().padStart(4, '0'))
        }
        return if (sb.isEmpty()) "0" else sb.toString()
    }

    companion object {
        private const val BASE = 10_000
        private val NUMBER = Regex("""^([+-])?(\d+)(?:\.(\d+))?$""")
        val ZERO = Decimal(intArrayOf(0), false, 0)

        /** Acepta "12", "-3.50", "0.000001". Devuelve null si el texto no es un número decimal. */
        fun parse(text: String): Decimal? {
            val m = NUMBER.matchEntire(text.trim()) ?: return null
            val frac = m.groupValues[3]
            return of(parseMag(m.groupValues[2] + frac), m.groupValues[1] == "-", frac.length)
        }

        fun of(value: Int): Decimal = parse(value.toString())!!

        private fun of(mag: IntArray, negative: Boolean, scale: Int) = Decimal(trim(mag), negative, scale)

        private fun parseMag(d: String): IntArray {
            val clean = d.trimStart('0').ifEmpty { "0" }
            val out = IntArray((clean.length + 3) / 4)
            var end = clean.length
            var i = 0
            while (end > 0) { val start = maxOf(0, end - 4); out[i++] = clean.substring(start, end).toInt(); end = start }
            return out
        }

        private fun trim(a: IntArray): IntArray {
            var n = a.size
            while (n > 1 && a[n - 1] == 0) n--
            return if (n == a.size) a else a.copyOf(n)
        }

        private fun cmp(a: IntArray, b: IntArray): Int {
            val x = trim(a); val y = trim(b)
            if (x.size != y.size) return if (x.size > y.size) 1 else -1
            for (i in x.indices.reversed()) if (x[i] != y[i]) return if (x[i] > y[i]) 1 else -1
            return 0
        }

        private fun add(a: IntArray, b: IntArray): IntArray {
            val out = IntArray(maxOf(a.size, b.size) + 1)
            var carry = 0
            for (i in out.indices) {
                val s = (a.getOrElse(i) { 0 }) + (b.getOrElse(i) { 0 }) + carry
                out[i] = s % BASE; carry = s / BASE
            }
            return trim(out)
        }

        /** a - b con a >= b. */
        private fun sub(a: IntArray, b: IntArray): IntArray {
            val out = IntArray(a.size)
            var borrow = 0
            for (i in a.indices) {
                var s = a[i] - (b.getOrElse(i) { 0 }) - borrow
                borrow = if (s < 0) { s += BASE; 1 } else 0
                out[i] = s
            }
            return trim(out)
        }

        private fun mul(a: IntArray, b: IntArray): IntArray {
            val acc = LongArray(a.size + b.size + 1)
            for (i in a.indices) for (j in b.indices) acc[i + j] += a[i].toLong() * b[j]
            val out = IntArray(acc.size)
            var carry = 0L
            for (k in acc.indices) { val s = acc[k] + carry; out[k] = (s % BASE).toInt(); carry = s / BASE }
            return trim(out)
        }
    }
}
