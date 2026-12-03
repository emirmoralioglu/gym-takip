package com.emir.gym.assistant

import com.emir.gym.data.ActivityLevel
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.CalorieChoice
import com.emir.gym.data.CalorieGoalMode
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.Sex
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalorieToolTest {
    private val today = LocalDate.of(2026, 12, 3)
    private fun run(d: AssistantData) = ReadTools.run("get_calorie_needs", Js.parse("{}")!!, today, d)!!

    @Test fun computesWithoutWriting() {
        val d = emptyData(NutritionGoals(bodyWeightKg = 80.0, calories = 2500)).copy(
            profile = BodyProfile(180.0, 30, Sex.MALE), calorieChoice = CalorieChoice(goal = CalorieGoalMode.GAIN),
        )
        val r = run(d)
        assertFalse(r.isError)
        assertTrue(r.text, r.text.contains("BMR 1780 kcal") && r.text.contains("bakım ~2760") && r.text.contains("hedef ~3010 kcal (Kas kazan +250)"))
        assertTrue(r.text.contains("Kayıtlı kalori hedefi: 2500 kcal"))
        assertTrue(r.text.contains("tıbbi tavsiye değildir"))
        // Ham profil degerleri donmez.
        assertFalse(r.text.contains("180") || r.text.contains("30 yaş"))
    }

    @Test fun usesLatestWeighingOverSetting() {
        val d = emptyData(NutritionGoals(bodyWeightKg = 80.0)).copy(
            profile = BodyProfile(180.0, 30, Sex.MALE), weights = listOf(BodyWeight(LocalDate.of(2026, 12, 1).toEpochDay(), 90.0)),
            calorieChoice = CalorieChoice(ActivityLevel.SEDENTARY),
        )
        assertTrue(run(d).text.contains("BMR 1880 kcal"))
    }

    @Test fun missingDataNamesWhatIsMissing() {
        val t = run(emptyData()).text
        assertTrue(t, t.contains("hesaplanamadı") && t.contains("kilo, boy, yaş, cinsiyet"))
        val t2 = run(emptyData(NutritionGoals(bodyWeightKg = 80.0)).copy(profile = BodyProfile(180.0, null, Sex.MALE))).text
        assertTrue(t2, t2.contains("Eksik bilgi: yaş"))
    }

    @Test fun registeredAndSchemaValidForProviders() {
        val spec = ToolDefs.all.firstOrNull { it.name == "get_calorie_needs" }
        assertNotNull(spec)
        assertTrue(ReadTools.GET_CALORIE_NEEDS in ReadTools.NAMES)
        assertTrue("get_calorie_needs" !in ToolDefs.WRITE_TOOLS)
        val schema = Js.parse(spec!!.parametersJson)!!
        assertEquals("OBJECT", GeminiWire.convertSchema(schema).get("type").asText())
        assertTrue(SystemPrompt.FIXED.contains("get_calorie_needs"))
    }
}
