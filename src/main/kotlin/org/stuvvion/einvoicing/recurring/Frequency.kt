package org.stuvvion.einvoicing.recurring

import java.time.LocalDate

enum class Frequency {
    WEEKLY, MONTHLY, YEARLY;

    /** [anchorDay] es el día del mes elegido al crear: un 31 cae en el último día de los meses cortos y vuelve al 31 después. */
    fun next(from: LocalDate, anchorDay: Int): LocalDate = when (this) {
        WEEKLY -> from.plusWeeks(1)
        MONTHLY -> anchored(from.plusMonths(1), anchorDay)
        YEARLY -> anchored(from.plusYears(1), anchorDay)
    }

    private fun anchored(d: LocalDate, day: Int) = d.withDayOfMonth(minOf(day, d.lengthOfMonth()))
}
