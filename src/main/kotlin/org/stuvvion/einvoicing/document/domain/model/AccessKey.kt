package org.stuvvion.einvoicing.document.domain.model

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Clave de acceso de 49 dígitos (ficha técnica SRI v2.32, sección 5.x):
 * fecha(8 ddMMyyyy) + tipo comprobante(2) + RUC(13) + ambiente(1) + serie(6 = estab+ptoEmi) +
 * secuencial(9) + código numérico(8) + tipo emisión(1) + dígito verificador módulo 11 (1).
 */
@JvmInline
value class AccessKey private constructor(val value: String) {

    override fun toString(): String = value

    companion object {
        const val LENGTH = 49
        private val DATE = DateTimeFormatter.ofPattern("ddMMyyyy")
        private val WEIGHTS = intArrayOf(2, 3, 4, 5, 6, 7)

        fun generate(
            issueDate: LocalDate,
            type: DocumentType,
            ruc: String,
            environment: SriEnvironment,
            establishment: String,
            emissionPoint: String,
            sequential: Int,
            numericCode: String,
        ): AccessKey {
            require(ruc.matches(Regex("^[0-9]{13}$"))) { "RUC debe tener 13 dígitos" }
            require(establishment.matches(Regex("^[0-9]{3}$"))) { "establecimiento debe tener 3 dígitos" }
            require(emissionPoint.matches(Regex("^[0-9]{3}$"))) { "punto de emisión debe tener 3 dígitos" }
            require(sequential in 1..999_999_999) { "secuencial fuera de rango" }
            require(numericCode.matches(Regex("^[0-9]{8}$"))) { "código numérico debe tener 8 dígitos" }
            val base = issueDate.format(DATE) +
                type.code +
                ruc +
                environment.code.toString() +
                establishment + emissionPoint +
                sequential.toString().padStart(9, '0') +
                numericCode +
                "1" // tipo de emisión normal: único válido en esquema offline (Tabla 2)
            check(base.length == LENGTH - 1) { "base de clave inválida: longitud ${base.length}" }
            return AccessKey(base + checkDigit(base))
        }

        fun parse(raw: String): AccessKey {
            require(raw.matches(Regex("^[0-9]{49}$"))) { "la clave de acceso debe tener 49 dígitos" }
            require(checkDigit(raw.substring(0, 48)) == raw[48].digitToInt()) { "dígito verificador inválido" }
            return AccessKey(raw)
        }

        /** Módulo 11: pesos 2..7 cíclicos de derecha a izquierda; 11 -> 0; 10 -> 1. */
        fun checkDigit(base48: String): Int {
            var sum = 0
            for ((i, ch) in base48.reversed().withIndex()) {
                sum += ch.digitToInt() * WEIGHTS[i % WEIGHTS.size]
            }
            val r = 11 - (sum % 11)
            return when (r) {
                11 -> 0
                10 -> 1
                else -> r
            }
        }
    }
}
