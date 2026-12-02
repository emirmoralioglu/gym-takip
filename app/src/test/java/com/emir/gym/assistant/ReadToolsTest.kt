package com.emir.gym.assistant

import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.CustomExercise
import com.emir.gym.data.Meal
import com.emir.gym.data.MealType
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.Sex
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY: LocalDate = LocalDate.of(2026, 12, 3) // Persembe
private fun ed(s: String) = LocalDate.parse(s).toEpochDay()
private var nextId = 1L
private fun we(day: String, ex: String, reps: Int, kg: Double, sets: Int = 1, group: String = "", note: String = "") =
    WorkoutEntry(nextId++, ed(day), ex, sets, reps, kg, note, group)

private fun data(
    entries: List<WorkoutEntry> = emptyList(),
    meals: List<Meal> = emptyList(),
    water: List<WaterLog> = emptyList(),
    weights: List<BodyWeight> = emptyList(),
    goals: NutritionGoals = NutritionGoals(),
    planDays: List<PlanDay> = emptyList(),
    planEx: List<PlanExercise> = emptyList(),
    meas: List<BodyMeasurement> = emptyList(),
    profile: BodyProfile = BodyProfile(),
    custom: List<CustomExercise> = emptyList(),
) = emptyData(goals).copy(
    entries = entries, meals = meals, water = water, weights = weights, planDays = planDays, planExercises = planEx,
    measurements = meas, profile = profile, custom = custom,
)

private fun call(name: String, args: String, d: AssistantData, today: LocalDate = TODAY): ReadResult =
    ReadTools.run(name, Js.parse(args)!!, today, d)!!

class ReadToolsCoreTest {
    @Test fun clipKeepsShortAndCutsLongWithNote() {
        assertEquals("abc", ReadToolsCore.clip("abc"))
        val long = (1..2000).joinToString("\n") { "satır $it" }
        val c = ReadToolsCore.clip(long)
        assertTrue(c.length <= ReadToolsCore.MAX_CHARS)
        assertTrue(c.contains("kırpıldı"))
        assertFalse(c.contains("satır 2000"))
    }

    @Test fun rangeDefaultsToLast14Days() {
        val r = ReadToolsCore.resolveRange(null, null, TODAY, 14, 120) as ReadToolsCore.Range.Ok
        assertEquals(TODAY, r.to)
        assertEquals(TODAY.minusDays(13), r.from)
        assertTrue(r.notes.isEmpty())
    }

    @Test fun rangeClipsFutureToToday() {
        val r = ReadToolsCore.resolveRange("2026-11-30", "2027-05-01", TODAY, 14, 120) as ReadToolsCore.Range.Ok
        assertEquals(TODAY, r.to)
        assertTrue(r.notes.any { it.contains("bugüne") })
        val f = ReadToolsCore.resolveRange("2027-01-01", null, TODAY, 14, 120) as ReadToolsCore.Range.Ok
        assertEquals(TODAY, f.from); assertEquals(TODAY, f.to)
    }

    @Test fun rangeSwapsReversedDates() {
        val r = ReadToolsCore.resolveRange("2026-12-01", "2026-11-25", TODAY, 14, 120) as ReadToolsCore.Range.Ok
        assertEquals(LocalDate.parse("2026-11-25"), r.from)
        assertEquals(LocalDate.parse("2026-12-01"), r.to)
        assertTrue(r.notes.any { it.contains("yer değiştirdi") })
    }

    @Test fun rangeUpperBoundClipsFromToLast120Days() {
        val r = ReadToolsCore.resolveRange("2020-01-01", null, TODAY, 14, 120) as ReadToolsCore.Range.Ok
        assertEquals(120, r.days)
        assertEquals(TODAY, r.to)
        assertTrue(r.notes.any { it.contains("120") })
    }

    @Test fun rangeBadFormat() {
        assertTrue(ReadToolsCore.resolveRange("dün", null, TODAY, 14, 120) is ReadToolsCore.Range.Bad)
        assertTrue(ReadToolsCore.resolveRange(null, "2026-13-40", TODAY, 14, 120) is ReadToolsCore.Range.Bad)
    }

    @Test fun weekStartsAreMondaysIncludingCurrent() {
        val w = ReadToolsCore.weekStarts(TODAY, 3)
        assertEquals(listOf("2026-11-16", "2026-11-23", "2026-11-30"), w.map { it.toString() })
    }

    @Test fun unknownNameGivesThreeSuggestions() {
        val m = ReadToolsCore.matchExercise("Bnch prss", emptyList(), emptyList())
        assertTrue(m is ReadToolsCore.Match.NotFound)
        val s = (m as ReadToolsCore.Match.NotFound).suggestions
        assertEquals(3, s.size)
        assertTrue(s.contains("Bench press"))
    }

    @Test fun aliasAndPartialAndCustomMatch() {
        val c = listOf(CustomExercise("Zottirik press", "GOGUS"))
        fun name(q: String) = (ReadToolsCore.matchExercise(q, emptyList(), c) as? ReadToolsCore.Match.Ok)?.found?.name
        assertEquals("Chest press machine", name("göğüs presi"))
        assertEquals("Pull-up", name("pull up"))
        assertEquals("Pull-up", name("BARFİKS"))
        assertEquals("Bench press", name("bench"))
        assertEquals("Zottirik press", name("zottirik"))
        assertNull(name("press")) // birden cok hareket: belirsiz
        assertEquals("Squat", name("squat"))
    }
}

class ReadToolsHistoryTest {
    private val d = data(
        entries = listOf(
            we("2026-12-01", "Chest press machine", 8, 35.0), we("2026-12-01", "Chest press machine", 8, 35.0),
            we("2026-12-01", "Squat", 5, 60.0, note = "SIR-NOT-ASLA"),
            we("2026-11-20", "Chest press machine", 8, 30.0),
            we("2026-04-01", "Squat", 5, 50.0), // 120 gunden eski
        ),
    )

    @Test fun rowsAreGroupedPerDayWithSetCounts() {
        val t = call("get_workout_history", "{}", d).text
        assertTrue(t, t.contains("2026-12-01 · Chest press machine 2×8 @ 35"))
        assertTrue(t.contains("2026-12-01 · Squat 1×5 @ 60"))
        assertTrue(t.contains("2026-11-20 · Chest press machine 1×8 @ 30"))
        assertTrue(t, t.contains("2 gün") && t.contains("toplam 4 set"))
        assertFalse("not metni donmez", t.contains("SIR-NOT-ASLA"))
    }

    @Test fun exerciseFilterAndNotFoundSuggestions() {
        val t = call("get_workout_history", """{"exercise":"squat","from":"2026-01-01"}""", d).text
        assertTrue(t.contains("Squat")); assertFalse(t.contains("Chest press"))
        val nf = call("get_workout_history", """{"exercise":"Chst prss mchine"}""", d)
        assertFalse(nf.isError)
        assertTrue(nf.text, nf.text.contains("bu adla kayıt bulunamadı", ignoreCase = true) && nf.text.contains("benzer adlar") && nf.text.contains("Chest press machine"))
    }

    @Test fun emptyAndFutureAndRangeLimit() {
        assertTrue(call("get_workout_history", """{"from":"2026-06-01","to":"2026-06-10"}""", d).text.contains("kayıt yok"))
        val fut = call("get_workout_history", """{"to":"2030-01-01"}""", d).text
        assertTrue(fut, fut.contains("bugüne kırpıldı") && fut.contains("2026-12-03"))
        val big = call("get_workout_history", """{"from":"2020-01-01"}""", d).text
        assertTrue(big, big.contains("120 gün"))
        assertFalse("120 gunden eski kayit gelmemeli", big.contains("2026-04-01"))
    }

    @Test fun rowLimitTruncatesWithNote() {
        val many = (1..100).map { we(LocalDate.of(2026, 12, 3).minusDays((it % 50).toLong()).toString(), "Ex$it", 8, it + 1.0) }
        val r = call("get_workout_history", """{"from":"2026-10-01"}""", data(many)).text
        assertTrue(r, r.contains("kırpıldı"))
        assertTrue(r.contains("toplam 100 set"))
        assertTrue(r.lines().count { it.contains(" · ") } <= ReadTools.HISTORY_MAX_LINES)
        assertTrue(r.length <= ReadToolsCore.MAX_CHARS)
        val lim = call("get_workout_history", """{"from":"2026-10-01","limit":5}""", data(many)).text
        assertEquals(5, lim.lines().count { it.contains(" · ") })
    }

    @Test fun badArgsAreErrors() {
        assertTrue(call("get_workout_history", """{"from":"dün"}""", d).isError)
        assertTrue(call("get_workout_history", """{"from":5}""", d).isError)
        assertTrue(call("get_workout_history", """{"limit":"x"}""", d).isError)
    }
}

class ReadToolsProgressTest {
    private fun week(ws: String, kg: Double, reps: Int = 8) = we(LocalDate.parse(ws).plusDays(1).toString(), "Bench press", reps, kg, sets = 3)

    @Test fun trendRule() {
        assertNull(ReadToolsTraining.trend(listOf(50.0, 55.0)))
        assertEquals(ReadToolsTraining.Trend.UP, ReadToolsTraining.trend(listOf(50.0, 52.5, 55.0)))
        assertEquals(ReadToolsTraining.Trend.DOWN, ReadToolsTraining.trend(listOf(55.0, 52.5, 50.0)))
        assertEquals(ReadToolsTraining.Trend.FLAT, ReadToolsTraining.trend(listOf(50.0, 50.0, 50.0, 50.0)))
        // Esik: tam %2.5 artis UP, altinda FLAT
        assertEquals(ReadToolsTraining.Trend.UP, ReadToolsTraining.trend(listOf(100.0, 100.0, 102.5, 102.5)))
        assertEquals(ReadToolsTraining.Trend.FLAT, ReadToolsTraining.trend(listOf(100.0, 100.0, 102.4, 102.4)))
        assertEquals(ReadToolsTraining.Trend.DOWN, ReadToolsTraining.trend(listOf(100.0, 100.0, 97.5, 97.5)))
    }

    @Test fun weeklyRowsWithOneRmOnlyForUpTo12Reps() {
        val d = data(listOf(week("2026-11-16", 50.0), week("2026-11-23", 52.5), week("2026-11-30", 55.0), we("2026-11-17", "Bench press", 15, 80.0)))
        val t = call("get_exercise_progress", """{"exercise":"Bench press","weeks":3}""", d).text
        assertTrue(t, t.contains("2026-11-16 haftası: en ağır 80 kg, tahmini 1RM 63.33 kg"))
        assertTrue(t, t.contains("2026-11-30 haftası: en ağır 55 kg"))
        assertTrue(t, t.contains("Trend:"))
    }

    @Test fun trendInResultAndInsufficient() {
        val up = data(listOf(week("2026-11-09", 50.0), week("2026-11-16", 52.5), week("2026-11-23", 55.0), week("2026-11-30", 57.5)))
        assertTrue(call("get_exercise_progress", """{"exercise":"bench"}""", up).text.contains("Trend: artıyor"))
        val few = data(listOf(week("2026-11-23", 55.0), week("2026-11-30", 57.5)))
        assertTrue(call("get_exercise_progress", """{"exercise":"bench"}""", few).text.contains("yeterli veri yok"))
    }

    @Test fun emptyWeeksClampAndNotFound() {
        val d = data(listOf(week("2026-11-30", 55.0)))
        assertTrue(call("get_exercise_progress", """{"exercise":"Squat"}""", d).text.contains("kayıt yok"))
        val c = call("get_exercise_progress", """{"exercise":"Bench press","weeks":99}""", d).text
        assertTrue(c, c.contains("son 26 hafta") && c.contains("en çok 26"))
        assertTrue(call("get_exercise_progress", "{}", d).isError)
        assertTrue(call("get_exercise_progress", """{"exercise":"xyzq"}""", d).text.contains("benzer adlar"))
    }

    @Test fun recordsWithDatesAndNoData() {
        val d = data(listOf(we("2026-11-01", "Bench press", 5, 60.0), we("2026-11-10", "Bench press", 8, 55.0), we("2026-11-12", "Bench press", 15, 40.0)))
        val t = call("get_records", """{"exercise":"Bench press"}""", d).text
        assertTrue(t, t.contains("en ağır 60 kg (2026-11-01)"))
        assertTrue(t, t.contains("tahmini 1RM 70 kg (2026-11-01)")) // 60*(1+5/30)=70; 55*(1+8/30)=69.67
        assertTrue(call("get_records", "{}", data()).text.contains("kayıt yok"))
        assertTrue(call("get_records", "{}", d).text.contains("Bench press"))
    }
}

class ReadToolsMuscleTest {
    @Test fun totalsPerGroupAndPlanRatio() {
        val e = listOf(
            we("2026-11-24", "Bench press", 8, 50.0, sets = 3, group = "GOGUS"),
            we("2026-11-25", "Squat", 8, 60.0, sets = 4, group = "BACAK"),
            we("2026-11-26", "Lat pulldown", 8, 40.0, sets = 2), // grup bos: katalogdan SIRT
            we("2026-12-01", "Bench press", 8, 50.0, sets = 3, group = "GOGUS"),
            we("2026-12-02", "Mystery move", 8, 10.0, sets = 1), // katalogda yok -> Diger
        )
        val plan = data(
            e, planDays = listOf(PlanDay(1, "A", PlanDayType.AGIRLIK), PlanDay(2, "Yuzme", PlanDayType.YUZME)),
            planEx = listOf(PlanExercise(1, 1, 0, "Bench press", "GOGUS", sets = 6), PlanExercise(2, 2, 0, "Squat", "BACAK", sets = 4)),
        )
        val t = call("get_muscle_distribution", """{"weeks":2}""", plan).text
        assertTrue(t, t.contains("2026-11-23 haftası: Göğüs 3, Sırt 2, Bacak 4"))
        assertTrue(t, t.contains("2026-11-30 haftası (devam ediyor): Göğüs 3, Diğer 1"))
        assertTrue(t, t.contains("Toplam: Göğüs 6, Sırt 2, Bacak 4, Diğer 1 (toplam 13 set)"))
        // Yalniz tamamlanan hafta: Gogus 3/6; Bacak plani yuzme gununde -> planda sayilmaz
        assertTrue(t, t.contains("Göğüs 3/6 (%50)"))
        assertFalse(t, t.contains("Bacak 4/"))
        assertTrue(t, t.contains("Planda olmayan ama yapılan"))
    }

    @Test fun emptyData() {
        assertTrue(call("get_muscle_distribution", "{}", data()).text.contains("kayıt yok"))
    }
}

class ReadToolsSuggestTest {
    private fun s(vararg rows: WorkoutEntry, plan: List<PlanExercise> = emptyList()) =
        call("suggest_weight", """{"exercise":"Bench press"}""", data(rows.toList(), planEx = plan)).text

    @Test fun insufficientData() {
        assertTrue(s().contains("yeterli veri yok"))
        assertTrue(s(we("2026-11-20", "Bench press", 8, 40.0)).contains("yeterli veri yok"))
        assertTrue(call("suggest_weight", """{"exercise":"Bench press"}""", data()).text.contains("öneri yok"))
    }

    @Test fun increaseUpperBody2_5() {
        val t = s(we("2026-11-13", "Bench press", 8, 40.0), we("2026-11-20", "Bench press", 8, 40.0), we("2026-11-20", "Bench press", 9, 40.0))
        assertTrue(t, t.contains("42.5 kg (artır)"))
        assertTrue(t.contains("ÖNERİDİR"))
        assertTrue(t.contains("2026-11-20"))
    }

    @Test fun increaseLowerBody5() {
        val t = call("suggest_weight", """{"exercise":"Leg press"}""", data(listOf(we("2026-11-13", "Leg press", 8, 100.0), we("2026-11-20", "Leg press", 8, 100.0)))).text
        assertTrue(t, t.contains("105 kg (artır)"))
        val sq = call("suggest_weight", """{"exercise":"squat"}""", data(listOf(we("2026-11-13", "Squat", 8, 60.0), we("2026-11-20", "Squat", 8, 60.0)))).text
        assertTrue(sq, sq.contains("65 kg (artır)"))
    }

    @Test fun missedRepsKeepsSameWeight() {
        val t = s(we("2026-11-13", "Bench press", 8, 40.0), we("2026-11-20", "Bench press", 8, 40.0), we("2026-11-20", "Bench press", 6, 40.0))
        assertTrue(t, t.contains("40 kg (aynı)"))
    }

    @Test fun twoMissesInARowDeloads() {
        val t = s(we("2026-11-06", "Bench press", 8, 40.0), we("2026-11-13", "Bench press", 6, 40.0), we("2026-11-20", "Bench press", 5, 40.0))
        assertTrue(t, t.contains("deload"))
        assertTrue(t, t.contains("36 kg") || t.contains("35 kg"))
        assertEquals(35.0, ReadToolsTraining.deloadKg(40.0), 0.0) // 36 -> 2.5'e yuvarla = 35
        assertTrue(ReadToolsTraining.deloadKg(2.5) < 2.5)
        assertEquals(0.0, ReadToolsTraining.deloadKg(1.0), 0.0)
    }

    @Test fun planTargetRepsIsUsed() {
        val plan = listOf(PlanExercise(1, 1, 0, "Bench press", "GOGUS", targetReps = 10))
        val t = s(we("2026-11-13", "Bench press", 10, 40.0), we("2026-11-20", "Bench press", 8, 40.0), plan = plan)
        assertTrue(t, t.contains("(aynı)") && t.contains("hedef 10 tekrar"))
    }

    @Test fun onlyTopWeightSetsCountAndBodyweightIgnored() {
        // Isinma seti (az tekrar, hafif) hit'i bozmaz; 0 kg satirlari sayilmaz.
        val t = s(
            we("2026-11-13", "Bench press", 8, 40.0), we("2026-11-20", "Bench press", 3, 20.0), we("2026-11-20", "Bench press", 8, 40.0), we("2026-11-20", "Bench press", 12, 0.0),
        )
        assertTrue(t, t.contains("42.5 kg (artır)"))
    }

    @Test fun multiSetRowCountsEachSetAndUsesLastThreeSessions() {
        val t = s(
            we("2026-10-01", "Bench press", 3, 10.0), we("2026-11-06", "Bench press", 8, 40.0, sets = 3),
            we("2026-11-13", "Bench press", 8, 40.0, sets = 3), we("2026-11-20", "Bench press", 8, 40.0, sets = 3),
        )
        assertEquals(3, Regex("tekrarlar 8/8/8").findAll(t).count())
        assertFalse(t.contains("2026-10-01"))
    }

    @Test fun unknownExerciseSuggestsNames() {
        assertTrue(call("suggest_weight", """{"exercise":"qwxz"}""", data()).text.contains("benzer adlar"))
    }
}

class ReadToolsBodyTest {
    private val goals = NutritionGoals(bodyWeightKg = 80.0, calories = 2500, waterMl = 2500)

    @Test fun nutritionRangeAveragesOnlyDaysWithData() {
        val d = data(
            meals = listOf(
                Meal(1, ed("2026-12-01"), MealType.OGLE, "SIR-YEMEK", 100.0, 1800), Meal(2, ed("2026-12-01"), MealType.AKSAM, "", 60.0, 600),
                Meal(3, ed("2026-12-02"), MealType.OGLE, "", 140.0, 2000),
            ),
            water = listOf(WaterLog(1, ed("2026-12-01"), 2000)), goals = goals,
        )
        val t = call("get_nutrition_range", """{"from":"2026-11-28","to":"2026-12-03"}""", d).text
        assertTrue(t, t.contains("2026-12-01: protein 160 g, 2400 kcal, su 2000/2500 ml"))
        assertTrue(t, t.contains("2026-12-02: protein 140 g, 2000 kcal, su 0/2500 ml"))
        assertTrue(t, t.contains("2 günde kayıt var, 4 günde yok"))
        assertTrue(t, t.contains("protein 150 g (2 gün), hedef aralığında"))
        assertTrue(t, t.contains("kalori 2200 kcal (2 gün)") && t.contains("su 2000 ml (1 gün)"))
        assertTrue(t.contains("128-160 g"))
        assertFalse("serbest metin donmez", t.contains("SIR-YEMEK"))
    }

    @Test fun nutritionNoDataAndNoGoalsDoNotInvent() {
        assertTrue(call("get_nutrition_range", "{}", data()).text.contains("kayıt yok"))
        val t = call("get_nutrition_range", "{}", data(meals = listOf(Meal(1, ed("2026-12-02"), MealType.OGLE, "", 50.0, 500)))).text
        assertTrue(t, t.contains("protein yok (kilo bilinmiyor)") && t.contains("kalori yok"))
        assertFalse(t.contains("hedef aralığ"))
    }

    @Test fun nutritionRangeCappedAt31Days() {
        val t = call("get_nutrition_range", """{"from":"2026-01-01"}""", data(meals = listOf(Meal(1, ed("2026-12-02"), MealType.OGLE, "", 50.0, 500)))).text
        assertTrue(t, t.contains("en çok 31"))
        assertTrue(t.contains("2026-11-03 – 2026-12-03"))
    }

    @Test fun bodyTrendFullData() {
        val d = data(
            weights = listOf(BodyWeight(ed("2026-11-01"), 82.0), BodyWeight(ed("2026-12-01"), 80.0)),
            meas = listOf(BodyMeasurement(ed("2026-11-01"), 90.0, 38.0, null), BodyMeasurement(ed("2026-12-01"), 88.0, 38.0, null)),
            profile = BodyProfile(180.0, 30, Sex.MALE),
        )
        val t = call("get_body_trend", "{}", d).text
        assertTrue(t, t.contains("82 → 80 kg (-2 kg)"))
        assertTrue(t, t.contains("Bel: 2026-11-01 90; 2026-12-01 88 cm (ilk→son -2 cm)"))
        assertTrue(t, t.contains("VKİ: 24.7 (normal)"))
        assertTrue(t, Regex("Donanma yöntemi\\): %\\d").containsMatchIn(t))
        assertTrue(t, Regex("Deurenberg\\): %\\d").containsMatchIn(t))
        assertFalse("boy/yas dondurulmez", t.contains("180"))
        assertTrue(t.contains("Kalça: kayıt yok"))
    }

    @Test fun bodyTrendMissingDataSaysSo() {
        val d = data(weights = listOf(BodyWeight(ed("2026-12-01"), 80.0)))
        val t = call("get_body_trend", "{}", d).text
        assertTrue(t, t.contains("VKİ: null eksik veri: boy"))
        assertTrue(t, t.contains("Donanma yöntemi): null eksik veri: cinsiyet, boy, bel ölçüsü, boyun ölçüsü"))
        assertTrue(t, t.contains("Deurenberg): null eksik veri: boy, yaş, cinsiyet"))
        assertTrue(t.contains("tek tartı"))
        assertTrue(call("get_body_trend", "{}", data()).text.contains("kayıt yok"))
    }

    @Test fun bodySeriesIsSampledTo20Points() {
        val w = (0 until 60).map { BodyWeight(ed("2026-10-01") + it, 80.0 - it * 0.01) }
        val t = call("get_body_trend", """{"from":"2026-10-01"}""", data(weights = w)).text
        assertTrue(t, t.contains("20 nokta gösteriliyor"))
        assertTrue(t.contains("2026-10-01 80"))
        assertTrue(t.length <= ReadToolsCore.MAX_CHARS)
    }

    @Test fun weeklyReportUsesExistingLogicAndWeekBoundary() {
        val e = listOf(we("2026-11-30", "Bench press", 8, 50.0, sets = 3), we("2026-11-29", "Bench press", 8, 40.0, sets = 3))
        val d = data(e, goals = goals)
        // 2026-12-03 (Persembe) haftasi: Pzt 11-30; Pazar 11-29 onceki haftaya aittir.
        val t = call("get_weekly_report", "{}", d).text
        assertTrue(t, t.contains("Hafta: 2026-11-30 – 2026-12-06"))
        assertTrue(t, t.contains("Toplam set: 3; tonaj: 1200 kg"))
        val prev = call("get_weekly_report", """{"week_start":"2026-11-29"}""", d).text
        assertTrue(prev, prev.contains("Hafta: 2026-11-23 – 2026-11-29") && prev.contains("Toplam set: 3; tonaj: 960 kg"))
        val fut = call("get_weekly_report", """{"week_start":"2027-03-01"}""", d).text
        assertTrue(fut, fut.contains("2026-11-30") && fut.contains("bugüne kırpıldı"))
        assertTrue(call("get_weekly_report", """{"week_start":"x"}""", d).isError)
        assertTrue(call("get_weekly_report", "{}", data()).text.contains("kayıt yok"))
    }

    @Test fun remainingTargets() {
        val d = data(
            meals = listOf(Meal(1, ed("2026-12-03"), MealType.OGLE, "", 60.0, 1000)),
            water = listOf(WaterLog(1, ed("2026-12-03"), 1000)), goals = goals,
            planDays = listOf(PlanDay(4, "Gün D", PlanDayType.AGIRLIK)),
            planEx = listOf(PlanExercise(1, 4, 0, "Chest press machine", "GOGUS", sets = 3)),
            entries = listOf(we("2026-12-03", "Chest press machine", 8, 35.0, sets = 2)),
        )
        val t = call("get_remaining_targets", "{}", d).text
        assertTrue(t, t.contains("kalan 68-100 g"))
        assertTrue(t, t.contains("kalan 1500 kcal"))
        assertTrue(t, t.contains("Su: 1000 / 2500 ml; kalan 1500 ml"))
        assertTrue(t, t.contains("Chest press machine 3×8 (yapılan set 2/3)"))
        assertTrue(t.contains("tıbbi tavsiye değildir"))
        val none = call("get_remaining_targets", """{"date":"2030-01-01"}""", data()).text
        assertTrue(none, none.contains("2026-12-03") && none.contains("hedef yok"))
        assertTrue(call("get_remaining_targets", """{"date":"abc"}""", data()).isError)
    }

    @Test fun remainingWaterIncludesAdditiveTarget() {
        val d = data(goals = goals.copy(waterMl = 3000)).copy(creatine = true)
        assertTrue(call("get_remaining_targets", "{}", d).text.contains("Su: 0 / 3500 ml"))
    }
}

class ReadToolsWiringTest {
    @Test fun allReadToolsAreDefinedAndPassGeminiRules() {
        val names = ToolDefs.all.map { it.name }
        ReadTools.NAMES.forEach { assertTrue(it, it in names) }
        assertEquals(names.size, names.toSet().size)
        for (t in ToolDefs.all.filter { it.name in ReadTools.NAMES }) {
            assertNotNull(t.name, Js.parse(t.parametersJson))
            assertFalse(t.parametersJson.contains("additionalProperties"))
            assertTrue(t.name !in ToolDefs.WRITE_TOOLS)
            val g = GeminiWire.convertSchema(Js.parse(t.parametersJson)!!)
            assertEquals("OBJECT", g.get("type").asText())
        }
        val body = Js.parse(OpenAiWire.buildBody(LlmRequest("m", "S", listOf(ChatMessage(Role.USER, listOf(Block.Text("a")))), ToolDefs.all, 100), true))!!
        assertEquals(ToolDefs.all.size, body.get("tools").size())
    }

    @Test fun executorReturnsReadResultsWithoutProposals() = kotlinx.coroutines.runBlocking {
        val store = FakeActionStore()
        val ex = ToolExecutor(store, RecordingWriter(), { data(listOf(we("2026-12-01", "Squat", 5, 60.0))) }, { true }, { TODAY }, { 1L })
        val r = ex.run(ToolCall("c1", "get_workout_history", """{"exercise":"Squat"}"""))
        assertFalse(r.isError); assertNull(r.actionId); assertFalse(r.written)
        assertTrue(r.text, r.text.contains("2026-12-01 · Squat 1×5 @ 60"))
        assertTrue(ex.run(ToolCall("c2", "get_records", "{bozuk")).isError)
    }

    @Test fun systemPromptTeachesReadTools() {
        val s = SystemPrompt.FIXED
        ReadTools.NAMES.forEach { assertTrue(it, s.contains(it)) }
        assertTrue(s.contains("kendi hissine göre"))
        assertTrue(s.contains("uydurma"))
    }

    @Test fun everyToolOutputIsCappedAt3000() {
        val big = (0 until 400).map { we(LocalDate.of(2026, 12, 3).minusDays((it % 100).toLong()).toString(), "Hareket ${it % 40}", 8, 10.0 + it) }
        val d = data(big)
        for (n in ReadTools.NAMES) {
            val a = if (n == ReadTools.GET_EXERCISE_PROGRESS || n == ReadTools.SUGGEST_WEIGHT) """{"exercise":"Hareket 3"}""" else "{}"
            assertTrue(n, call(n, a, d).text.length <= ReadToolsCore.MAX_CHARS)
        }
        assertTrue(call(ReadTools.GET_RECORDS, "{}", d).text.length <= ReadToolsCore.MAX_CHARS)
    }
}
