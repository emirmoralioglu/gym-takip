package com.emir.gym.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalorieNeedsTest {
    private val male = BodyProfile(heightCm = 180.0, age = 30, sex = Sex.MALE)
    private val female = BodyProfile(heightCm = 165.0, age = 25, sex = Sex.FEMALE)

    private fun ok(r: CalorieResult) = (r as CalorieResult.Ok).needs

    @Test fun maleKnownValues() {
        val n = ok(CalorieNeedsLogic.compute(80.0, male))
        assertEquals(1780, n.bmr)
        assertEquals(2760, n.maintenance) // 1780 x 1.55 = 2759 -> 10'a yuvarlanir
        assertEquals(2760, n.target)
        val gain = ok(CalorieNeedsLogic.compute(80.0, male, CalorieChoice(goal = CalorieGoalMode.GAIN)))
        assertEquals(3010, gain.target)
        assertEquals("BMR 1780 · Bakım ~2760 · Hedef ~3010 kcal", CalorieNeedsLogic.summary(gain))
    }

    @Test fun femaleUsesMinus161() {
        val n = ok(CalorieNeedsLogic.compute(60.0, female))
        assertEquals(1345, n.bmr)  // 600 + 1031.25 - 125 - 161
        assertEquals(2090, n.maintenance)
        assertEquals(1690, ok(CalorieNeedsLogic.compute(60.0, female, CalorieChoice(goal = CalorieGoalMode.LOSE))).target)
    }

    @Test fun activityFactors() {
        val factors = ActivityLevel.entries.map { it.factor }
        assertEquals(listOf(1.2, 1.375, 1.55, 1.725, 1.9), factors)
        assertEquals(2140, ok(CalorieNeedsLogic.compute(80.0, male, CalorieChoice(ActivityLevel.SEDENTARY))).maintenance)
        assertEquals(3380, ok(CalorieNeedsLogic.compute(80.0, male, CalorieChoice(ActivityLevel.VERY_HIGH))).maintenance)
    }

    @Test fun clampedToRange() {
        val tiny = BodyProfile(100.0, 14, Sex.FEMALE)
        assertEquals(1000, ok(CalorieNeedsLogic.compute(20.0, tiny, CalorieChoice(ActivityLevel.SEDENTARY, CalorieGoalMode.LOSE))).target)
        val huge = BodyProfile(250.0, 14, Sex.MALE)
        assertEquals(6000, ok(CalorieNeedsLogic.compute(500.0, huge, CalorieChoice(ActivityLevel.VERY_HIGH, CalorieGoalMode.GAIN))).target)
    }

    @Test fun missingDataNamesWhatIsMissing() {
        val r = CalorieNeedsLogic.compute(null, BodyProfile()) as CalorieResult.Missing
        assertEquals(listOf("kilo", "boy", "yaş", "cinsiyet"), r.fields)
        assertEquals(listOf("cinsiyet"), (CalorieNeedsLogic.compute(80.0, male.copy(sex = null)) as CalorieResult.Missing).fields)
        assertEquals(listOf("kilo"), (CalorieNeedsLogic.compute(0.0, male) as CalorieResult.Missing).fields)
        assertEquals(listOf("boy"), (CalorieNeedsLogic.compute(80.0, male.copy(heightCm = 50.0)) as CalorieResult.Missing).fields)
        assertTrue(CalorieNeedsLogic.missingText(listOf("boy", "yaş")).contains("boy, yaş"))
    }
}
