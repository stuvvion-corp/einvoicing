package org.stuvvion.einvoicing.contact.domain

/**
 * Validación de identificaciones de Ecuador (cédula y RUC) y tipos de identificación de la ficha técnica del SRI.
 * Puro: sin Spring ni I/O. Algoritmos: módulo 10 (cédula, RUC de persona natural), módulo 11 (sociedades privadas, tercer dígito 9;
 * entidades públicas, tercer dígito 6). Que el número sea matemáticamente válido NO prueba que exista en el SRI: para eso está la consulta.
 */
object EcuadorId {
    const val RUC = "04"
    const val CEDULA = "05"
    const val PASSPORT = "06"
    const val FINAL_CONSUMER = "07"
    const val FOREIGN = "08"
    const val FINAL_CONSUMER_ID = "9999999999999"
    val ID_TYPES = setOf(RUC, CEDULA, PASSPORT, FINAL_CONSUMER, FOREIGN)

    /** Tipo que corresponde a un número por su forma (13 dígitos = RUC, 10 = cédula); null si no es identificable. */
    fun detectType(id: String): String? = when {
        id == FINAL_CONSUMER_ID -> FINAL_CONSUMER
        id.length == 13 && id.all { it.isDigit() } -> RUC
        id.length == 10 && id.all { it.isDigit() } -> CEDULA
        else -> null
    }

    fun validate(idType: String, id: String): List<String> {
        if (idType !in ID_TYPES) return listOf("tipo de identificación inválido: $idType")
        if (id.isBlank()) return listOf("la identificación es obligatoria")
        return when (idType) {
            RUC -> validateRuc(id)
            CEDULA -> validateCedula(id)
            FINAL_CONSUMER -> if (id == FINAL_CONSUMER_ID) emptyList() else listOf("consumidor final debe ser $FINAL_CONSUMER_ID")
            else -> if (id.length in 3..20 && id.all { it.isLetterOrDigit() || it == '-' }) emptyList() else listOf("identificación de 3 a 20 caracteres alfanuméricos")
        }
    }

    fun isValidCedula(id: String): Boolean {
        if (id.length != 10 || !id.all { it.isDigit() }) return false
        val province = id.substring(0, 2).toInt()
        if (province !in 1..24 && province != 30) return false
        if (id[2].digitToInt() >= 6) return false
        var sum = 0
        for (i in 0 until 9) {
            var d = id[i].digitToInt() * (if (i % 2 == 0) 2 else 1)
            if (d > 9) d -= 9
            sum += d
        }
        return (10 - sum % 10) % 10 == id[9].digitToInt()
    }

    fun isValidRuc(id: String): Boolean = validateRuc(id).isEmpty()

    private fun validateCedula(id: String) =
        if (isValidCedula(id)) emptyList() else listOf("cédula inválida (10 dígitos, dígito verificador incorrecto)")

    private fun validateRuc(id: String): List<String> {
        if (id.length != 13 || !id.all { it.isDigit() }) return listOf("el RUC debe tener 13 dígitos")
        val third = id[2].digitToInt()
        val ok = when {
            third < 6 -> isValidCedula(id.substring(0, 10)) && id.substring(10).toInt() >= 1
            third == 6 -> mod11(id.substring(0, 9), intArrayOf(3, 2, 7, 6, 5, 4, 3, 2), 8) && id.substring(9).toInt() >= 1
            third == 9 -> mod11(id.substring(0, 10), intArrayOf(4, 3, 2, 7, 6, 5, 4, 3, 2), 9) && id.substring(10).toInt() >= 1
            else -> false
        }
        return if (ok) emptyList() else listOf("RUC inválido (dígito verificador o establecimiento incorrecto)")
    }

    private fun mod11(digits: String, coef: IntArray, checkIndex: Int): Boolean {
        var sum = 0
        for (i in coef.indices) sum += digits[i].digitToInt() * coef[i]
        val r = sum % 11
        val dv = if (r == 0) 0 else 11 - r
        return dv != 10 && dv == digits[checkIndex].digitToInt()
    }
}
