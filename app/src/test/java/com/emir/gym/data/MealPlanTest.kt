package com.emir.gym.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MealPlanTest {
    private fun meal(gun: Int = 1, extra: String = "") =
        """{"gun":$gun,"ogun":"Kahvaltı","yemek":"Yulaf","kcal":450,"protein":30,"malzemeler":[{"ad":"Yulaf","miktar":"80 g"},{"ad":"Süt","miktar":"200 ml"}]$extra}"""

    private fun ok(text: String) = (MealPlanCodec.parse(text) as PlanParse.Ok).plan
    private fun fail(text: String?) = (MealPlanCodec.parse(text) as PlanParse.Fail).reason

    @Test fun validObjectParses() {
        val p = ok("""{"plan":[${meal(1)},${meal(2)}]}""")
        assertEquals(2, p.meals.size)
        assertEquals(450, p.meals[0].kcal)
        assertEquals(2, p.meals[0].ingredients.size)
    }

    @Test fun topLevelArrayAndCodeFenceParse() {
        assertEquals(1, ok("[${meal()}]").meals.size)
        assertEquals(1, ok("Işte plan:\n```json\n{\"plan\":[${meal()}]}\n```").meals.size)
    }

    @Test fun brokenJsonGivesErrorNotCrash() {
        assertEquals(Reason.NOT_JSON, fail("{\"plan\":[{\"gun\":1,"))
        assertEquals(Reason.NOT_JSON, fail("merhaba"))
        assertEquals(Reason.EMPTY, fail("  "))
        assertEquals(Reason.EMPTY, fail(null))
        assertEquals(Reason.NO_MEALS, fail("""{"plan":[]}"""))
        assertEquals(Reason.NOT_JSON, fail("""{"foo":1}"""))
    }

    @Test fun missingOrBadFieldRejectsWholePlan() {
        assertEquals(Reason.BAD_MEAL, fail("""{"plan":[${meal()},{"gun":2,"ogun":"x","yemek":"y","kcal":1,"malzemeler":[]}]}""")) // protein yok
        assertEquals(Reason.BAD_MEAL, fail("""{"plan":[{"gun":9,"ogun":"x","yemek":"y","kcal":1,"protein":1,"malzemeler":[]}]}""")) // gun disi
        assertEquals(Reason.BAD_MEAL, fail("""{"plan":[{"gun":1,"ogun":"x","yemek":"","kcal":1,"protein":1,"malzemeler":[]}]}""")) // bos ad
        assertEquals(Reason.BAD_MEAL, fail("""{"plan":[{"gun":1,"ogun":"x","yemek":"y","kcal":-5,"protein":1,"malzemeler":[]}]}""")) // eksi
        assertEquals(Reason.BAD_MEAL, fail("""{"plan":[{"gun":1,"ogun":"x","yemek":"y","kcal":1,"protein":1,"malzemeler":[{"miktar":"1"}]}]}""")) // malzeme adi yok
        assertEquals(Reason.BAD_MEAL, fail("""{"plan":[7]}"""))
    }

    @Test fun encodeDecodeRoundTrip() {
        val p = ok("""{"plan":[${meal(1)},${meal(3)}]}""")
        assertEquals(p, MealPlanCodec.decode(MealPlanCodec.encode(p)))
        assertNull(MealPlanCodec.decode("bozuk"))
    }

    private fun plan(vararg ings: Pair<String, String>) = MealPlan(
        listOf(PlanMeal(1, "Öğle", "x", 1, 1, ings.map { PlanIngredient(it.first, it.second) })),
    )

    @Test fun sameNameAndUnitAreSummed() {
        val items = ShoppingList.merge(plan("Yulaf" to "80 g", "yulaf " to "50 g", "Süt" to "200 ml", "süt" to "300 ml"))
        assertEquals(2, items.size)
        assertEquals("130 g", items.first { it.name == "Yulaf" }.amount)
        assertEquals("500 ml", items.first { it.name == "Süt" }.amount)
    }

    @Test fun differentUnitsStaySeparate() {
        val items = ShoppingList.merge(plan("Süt" to "200 ml", "Süt" to "1 bardak"))
        assertEquals(2, items.size)
    }

    @Test fun decimalFractionAndUnparsedAmounts() {
        val items = ShoppingList.merge(plan("Yumurta" to "1,5 adet", "Yumurta" to "1/2 adet", "Tuz" to "azıcık", "Tuz" to "azıcık", "Limon" to ""))
        assertEquals("2 adet", items.first { it.name == "Yumurta" }.amount)
        assertEquals("azıcık ×2", items.first { it.name == "Tuz" }.amount)
        assertEquals("", items.first { it.name == "Limon" }.amount)
    }

    @Test fun turkishCaseInsensitiveNames() {
        // "I" ve "ı" tr yerelinde eslesir.
        assertEquals(1, ShoppingList.merge(plan("IspANAK" to "100 g", "ıspanak" to "100 g")).size)
    }

    @Test fun shareTextIsPlain() {
        val t = ShoppingList.shareText("Liste", ShoppingList.merge(plan("Yulaf" to "80 g", "Limon" to "")))
        assertEquals("Liste\n- Limon\n- Yulaf: 80 g", t)
    }

    @Test fun checkToggleAndClear() {
        val s = MealPlanStore(MemoryPlanStorage())
        val items = ShoppingList.merge(plan("Yulaf" to "80 g", "Süt" to "200 ml"))
        val k = items[0].key
        s.toggle(k, items)
        assertEquals(setOf(k), s.checked(items))
        s.toggle(k, items)
        assertTrue(s.checked(items).isEmpty())
        s.toggle(items[0].key, items); s.toggle(items[1].key, items)
        assertEquals(2, s.checked(items).size)
        s.clearChecked()
        assertTrue(s.checked(items).isEmpty())
        s.toggle("olmayan|anahtar", items)
        assertTrue(s.checked(items).isEmpty())
    }

    @Test fun checksSurviveReloadAndStaleKeysDrop() {
        val st = MemoryPlanStorage()
        val items = ShoppingList.merge(plan("Yulaf" to "80 g", "Süt" to "200 ml"))
        MealPlanStore(st).toggle(items[0].key, items)
        assertEquals(setOf(items[0].key), MealPlanStore(st).checked(items))
        assertTrue(MealPlanStore(st).checked(items.drop(1)).isEmpty())
    }

    @Test fun replacingPlanResetsChecks() {
        val st = MemoryPlanStorage()
        val s = MealPlanStore(st)
        val p1 = plan("Yulaf" to "80 g")
        s.replace(p1)
        val items = ShoppingList.merge(p1)
        s.toggle(items[0].key, items)
        assertEquals(1, s.checked(items).size)
        s.replace(p1) // ayni icerik bile olsa yeni plan = sifirla
        assertTrue(s.checked(items).isEmpty())
        assertEquals(p1, s.plan())
    }

    @Test fun badSavedPlanReadsAsNullAndPrefsPersist() {
        val st = MemoryPlanStorage()
        st.put("plan_json", "{bozuk")
        val s = MealPlanStore(st)
        assertNull(s.plan())
        s.setPrefs("fıstık alerjisi")
        assertEquals("fıstık alerjisi", MealPlanStore(st).prefs())
        s.setPrefs("")
        assertEquals("", s.prefs())
        s.setPrefs("a".repeat(900))
        assertEquals(MealPlanStore.MAX_PREFS, s.prefs().length)
    }

    @Test fun promptCarriesGoalsAndPrefsOnlyWhenPresent() {
        val a = MealPlanPrompt.user(2400, 150, "vejetaryen")
        assertTrue(a.contains("2400") && a.contains("150") && a.contains("vejetaryen"))
        val b = MealPlanPrompt.user(2400, null, "  ")
        assertFalse(b.contains("protein hedefi")); assertFalse(b.contains("tercih"))
        assertNotNull(b)
    }
}
