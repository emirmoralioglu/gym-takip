package com.emir.gym.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Beklenen degerler formullerden bagimsiz (elle/python ile) hesaplandi. */
class BodyLogicTest {
    // ---- VKI ----
    @Test fun bmi80kg180cm() = assertEquals(24.7, BodyLogic.bmi(80.0, 180.0)!!, 1e-9) // 24.691
    @Test fun bmi60kg165cm() = assertEquals(22.0, BodyLogic.bmi(60.0, 165.0)!!, 1e-9) // 22.039

    @Test fun bmiMissingOrInvalidInputs() {
        assertNull(BodyLogic.bmi(null, 180.0))
        assertNull(BodyLogic.bmi(80.0, null))
        assertNull(BodyLogic.bmi(0.0, 180.0))
        assertNull(BodyLogic.bmi(-5.0, 180.0))
        assertNull(BodyLogic.bmi(80.0, 99.9))
        assertNull(BodyLogic.bmi(80.0, 250.1))
        assertNull(BodyLogic.bmi(Double.NaN, 180.0))
    }

    @Test fun categoryBoundaries() {
        assertEquals(BmiCategory.LOW, BodyLogic.category(18.4))
        assertEquals(BmiCategory.NORMAL, BodyLogic.category(18.5))
        assertEquals(BmiCategory.NORMAL, BodyLogic.category(24.9))
        assertEquals(BmiCategory.OVER, BodyLogic.category(25.0))
        assertEquals(BmiCategory.OVER, BodyLogic.category(29.9))
        assertEquals(BmiCategory.OBESE, BodyLogic.category(30.0))
    }

    // ---- Donanma ----
    @Test fun navyMale() =
        assertEquals(16.1, BodyLogic.navyBodyFat(Sex.MALE, 180.0, 85.0, 38.0, null)!!, 1e-9) // 16.107

    @Test fun navyMaleIgnoresHip() =
        assertEquals(16.1, BodyLogic.navyBodyFat(Sex.MALE, 180.0, 85.0, 38.0, 100.0)!!, 1e-9)

    @Test fun navyFemale() =
        assertEquals(29.9, BodyLogic.navyBodyFat(Sex.FEMALE, 165.0, 75.0, 32.0, 100.0)!!, 1e-9) // 29.930

    @Test fun navyFemaleNeedsHip() = assertNull(BodyLogic.navyBodyFat(Sex.FEMALE, 165.0, 75.0, 32.0, null))

    @Test fun navyInvalidInputs() {
        assertNull(BodyLogic.navyBodyFat(null, 180.0, 85.0, 38.0, null))
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, null, 85.0, 38.0, null))
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, 180.0, 50.0, 50.0, null)) // bel == boyun
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, 180.0, 45.0, 60.0, null)) // bel < boyun
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, 180.0, 85.0, null, null))
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, 180.0, 39.9, 20.0, null)) // bel alt sinir disi
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, 180.0, 85.0, 70.1, null)) // boyun ust sinir disi
    }

    @Test fun navyResultOutsideRangeIsNull() {
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, 180.0, 40.0, 38.0, null)) // negatif yag
        assertNull(BodyLogic.navyBodyFat(Sex.MALE, 160.0, 200.0, 30.0, null)) // ~%72
    }

    // ---- Deurenberg ----
    @Test fun deurenbergMale() =
        assertEquals(20.3, BodyLogic.deurenbergBodyFat(80.0, 180.0, 30, Sex.MALE)!!, 1e-9) // 20.330

    @Test fun deurenbergFemale() =
        assertEquals(31.1, BodyLogic.deurenbergBodyFat(80.0, 180.0, 30, Sex.FEMALE)!!, 1e-9) // 31.130

    @Test fun deurenbergFemale60kg() =
        assertEquals(26.8, BodyLogic.deurenbergBodyFat(60.0, 165.0, 25, Sex.FEMALE)!!, 1e-9) // 26.796

    @Test fun deurenbergInvalidInputs() {
        assertNull(BodyLogic.deurenbergBodyFat(null, 180.0, 30, Sex.MALE))
        assertNull(BodyLogic.deurenbergBodyFat(80.0, null, 30, Sex.MALE))
        assertNull(BodyLogic.deurenbergBodyFat(80.0, 180.0, null, Sex.MALE))
        assertNull(BodyLogic.deurenbergBodyFat(80.0, 180.0, 13, Sex.MALE))
        assertNull(BodyLogic.deurenbergBodyFat(80.0, 180.0, 30, null))
        assertNull(BodyLogic.deurenbergBodyFat(40.0, 190.0, 14, Sex.MALE)) // negatif/2 alti
    }

    // ---- Kilo, dogrulama, girdi ----
    @Test fun weightPrefersLatestWeighInThenSettings() {
        val w = listOf(BodyWeight(10, 80.0), BodyWeight(12, 78.5), BodyWeight(11, 79.0))
        assertEquals(78.5, BodyLogic.weightKg(w, 90.0)!!, 0.0)
        assertEquals(90.0, BodyLogic.weightKg(emptyList(), 90.0)!!, 0.0)
        assertNull(BodyLogic.weightKg(emptyList(), null))
    }

    @Test fun profileValidation() {
        assertTrue(BodyLogic.validProfile(BodyProfile()))
        assertTrue(BodyLogic.validProfile(BodyProfile(100.0, 14, Sex.MALE)))
        assertTrue(BodyLogic.validProfile(BodyProfile(250.0, 100, Sex.FEMALE)))
        assertFalse(BodyLogic.validProfile(BodyProfile(99.9, 30, null)))
        assertFalse(BodyLogic.validProfile(BodyProfile(250.1, 30, null)))
        assertFalse(BodyLogic.validProfile(BodyProfile(180.0, 13, null)))
        assertFalse(BodyLogic.validProfile(BodyProfile(180.0, 101, null)))
    }

    @Test fun measurementValidation() {
        assertTrue(BodyLogic.validMeasurement(BodyMeasurement(1, 40.0, 20.0, 50.0)))
        assertTrue(BodyLogic.validMeasurement(BodyMeasurement(1, 250.0, 70.0, 250.0)))
        assertTrue(BodyLogic.validMeasurement(BodyMeasurement(1, 85.0, 38.0, null)))
        assertFalse(BodyLogic.validMeasurement(BodyMeasurement(1, 39.9, 38.0, null)))
        assertFalse(BodyLogic.validMeasurement(BodyMeasurement(1, 85.0, 70.1, null)))
        assertFalse(BodyLogic.validMeasurement(BodyMeasurement(1, 85.0, 38.0, 49.9)))
    }

    @Test fun parseAndSanitizeCm() {
        assertEquals(85.5, BodyLogic.parseCm("85,5")!!, 0.0)
        assertEquals(85.5, BodyLogic.parseCm("85.5")!!, 0.0)
        assertEquals(85.3, BodyLogic.parseCm("85.26")!!, 0.0)
        assertNull(BodyLogic.parseCm(""))
        assertNull(BodyLogic.parseCm("abc"))
        assertEquals("85.5", BodyLogic.sanitizeCm("85,5"))
        assertEquals("85.5", BodyLogic.sanitizeCm("85.57"))
        assertEquals("0.5", BodyLogic.sanitizeCm(",5"))
        assertEquals("123", BodyLogic.sanitizeCm("1234"))
    }
}
