package com.chimafok.todo

import com.chimafok.todo.data.*
import com.chimafok.todo.domain.*
import com.chimafok.todo.ui.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class QingTest {
    @Test fun rangesAndGaps() {
        val day = LocalDate.of(2026, 12, 12)
        val data = (729L downTo 0L).map { Weight(day.minusDays(it), 700 + it.toInt(), 0) }
        for (n in listOf(7, 30, 90, 365, 0)) assertEquals(if (n == 0) 730 else n, data.window(day, n).size)
        assertEquals(703, data.weekAverage(day, false))
        assertEquals(709, data.weekAverage(day, true))
        assertEquals(701, listOf(data.last(), data[727]).weekAverage(day, false))
        assertNull(listOf(data.last()).weekAverage(day, true))
        assertEquals(6830, parseWeight("68.3"))
        assertEquals(6820, parseWeight("68,2"))
        for (s in listOf("0", "3.", "-2", "9999", "1.234", "")) assertNull(parseWeight(s))
    }
}
