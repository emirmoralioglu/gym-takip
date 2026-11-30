package com.emir.gym.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WeightChartLogicTest {
    private fun w(day: Long, kg: Double) = BodyWeight(day, kg)

    @Test fun rangeFilter() {
        val s = listOf(w(100, 80.0), w(80, 81.0), w(72, 82.0), w(10, 90.0), w(101, 79.0))
        // today=100: 4 hf = epochDay > 72 ; gelecek (101) yok
        assertEquals(listOf(80L, 100L), WeightChartLogic.inRange(s, WeightRange.W4, 100).map { it.epochDay })
        assertEquals(listOf(10L, 72L, 80L, 100L, 101L), WeightChartLogic.inRange(s, WeightRange.ALL, 100).map { it.epochDay })
        assertEquals(listOf(72L, 80L, 100L), WeightChartLogic.inRange(s, WeightRange.W12, 100).map { it.epochDay }.filter { it >= 72 })
    }

    @Test fun movingAverageSevenDayWindow() {
        val s = listOf(w(1, 80.0), w(2, 82.0), w(8, 84.0), w(20, 70.0))
        val a = WeightChartLogic.movingAverage(s)
        assertEquals(80.0, a[0], 1e-9)
        assertEquals(81.0, a[1], 1e-9)
        assertEquals(83.0, a[2], 1e-9) // gun 2..8: 82 ve 84 (gun 1 pencere disi)
        assertEquals(70.0, a[3], 1e-9)
    }

    @Test fun cleanDropsInvalidAndSorts() {
        assertEquals(listOf(1L, 2L), WeightChartLogic.clean(listOf(w(2, 80.0), w(3, 0.0), w(1, 81.0))).map { it.epochDay })
    }
}
