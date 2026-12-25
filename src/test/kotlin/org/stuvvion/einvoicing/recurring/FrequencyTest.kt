package org.stuvvion.einvoicing.recurring

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class FrequencyTest {
    @Test fun `un dia 31 cae a fin de mes y vuelve al 31`() {
        val feb = Frequency.MONTHLY.next(LocalDate.of(2027, 1, 31), 31)
        assertEquals(LocalDate.of(2027, 2, 28), feb)
        assertEquals(LocalDate.of(2027, 3, 31), Frequency.MONTHLY.next(feb, 31))
        assertEquals(LocalDate.of(2027, 1, 8), Frequency.WEEKLY.next(LocalDate.of(2027, 1, 1), 1))
    }
}
