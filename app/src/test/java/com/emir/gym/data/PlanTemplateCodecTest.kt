package com.emir.gym.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTemplateCodecTest {
    private fun ex(name: String = "Squat", sets: Int = 3, reps: Int = 8, rest: Int = 90, note: String = "") =
        TemplateExercise(name, "BACAK", sets, reps, rest, note, false)

    private fun day(wd: Int, type: PlanDayType = PlanDayType.DINLENME, exercises: List<TemplateExercise> = emptyList()) =
        TemplateDay(wd, type, "Gün $wd", "", exercises)

    private fun valid(vararg overrides: TemplateDay): TemplateData =
        TemplateData((1..7).map { wd -> overrides.firstOrNull { it.weekday == wd } ?: day(wd) })

    @Test fun roundTripKeepsEverything() {
        val data = valid(
            TemplateDay(1, PlanDayType.AGIRLIK, "Üst çalışma", "Sonrası: sauna şğıöüç İ", listOf(
                TemplateExercise("Face pull", "OMUZ", 4, 12, 60, "duruş", true),
                ex("Squat", 5, 5, 180, "ağır"),
            )),
            TemplateDay(3, PlanDayType.YUZME, "Yüzme", "45 dk", emptyList()),
        )
        val json = PlanTemplateCodec.encode(data)
        assertTrue(json.contains("\"v\":1"))
        assertEquals(DecodeResult.Ok(data), PlanTemplateCodec.decode(json))
    }

    @Test fun validDataPasses() = assertNull(PlanTemplateCodec.validate(valid()))

    @Test fun rejectsWrongDayCount() {
        assertNotNull(PlanTemplateCodec.validate(TemplateData(valid().days.take(6))))
        assertNotNull(PlanTemplateCodec.validate(TemplateData(valid().days + day(1))))
        assertNotNull(PlanTemplateCodec.validate(TemplateData(emptyList())))
    }

    @Test fun rejectsDuplicateWeekday() {
        val dup = TemplateData(valid().days.map { if (it.weekday == 7) it.copy(weekday = 6) else it })
        assertEquals(7, dup.days.size)
        assertNotNull(PlanTemplateCodec.validate(dup))
        val json = PlanTemplateCodec.encode(dup)
        assertTrue(PlanTemplateCodec.decode(json) is DecodeResult.Err)
    }

    @Test fun rejectsWeekdayOutOfRange() {
        assertNotNull(PlanTemplateCodec.validate(TemplateData(valid().days.map { if (it.weekday == 7) it.copy(weekday = 8) else it })))
        assertNotNull(PlanTemplateCodec.validate(TemplateData(valid().days.map { if (it.weekday == 1) it.copy(weekday = 0) else it })))
    }

    private fun withEx(e: TemplateExercise) = valid(day(1, PlanDayType.AGIRLIK, listOf(e)))

    @Test fun setBounds() {
        assertNull(PlanTemplateCodec.validate(withEx(ex(sets = 1))))
        assertNull(PlanTemplateCodec.validate(withEx(ex(sets = 20))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(sets = 0))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(sets = 21))))
    }

    @Test fun repBounds() {
        assertNull(PlanTemplateCodec.validate(withEx(ex(reps = 1))))
        assertNull(PlanTemplateCodec.validate(withEx(ex(reps = 100))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(reps = 0))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(reps = 101))))
    }

    @Test fun restBounds() {
        assertNull(PlanTemplateCodec.validate(withEx(ex(rest = 10))))
        assertNull(PlanTemplateCodec.validate(withEx(ex(rest = 3600))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(rest = 9))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(rest = 3601))))
    }

    @Test fun nameAndNoteLengths() {
        assertNull(PlanTemplateCodec.validate(withEx(ex(name = "a".repeat(60)))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(name = "a".repeat(61)))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(name = "  "))))
        assertNull(PlanTemplateCodec.validate(withEx(ex(note = "n".repeat(200)))))
        assertNotNull(PlanTemplateCodec.validate(withEx(ex(note = "n".repeat(201)))))
        assertNotNull(PlanTemplateCodec.validate(valid(TemplateDay(2, PlanDayType.DINLENME, "t", "n".repeat(201), emptyList()))))
        assertNotNull(PlanTemplateCodec.validate(valid(TemplateDay(2, PlanDayType.DINLENME, "t".repeat(61), "", emptyList()))))
    }

    @Test fun customExerciseNameIsAccepted() {
        assertNull(PlanTemplateCodec.validate(withEx(ex(name = "Landmine press (özel)"))))
    }

    @Test fun invalidMuscleGroupRejected() {
        assertNotNull(PlanTemplateCodec.validate(withEx(ex().copy(muscleGroup = "BILINMEYEN"))))
        assertNull(PlanTemplateCodec.validate(withEx(ex().copy(muscleGroup = ""))))
    }

    @Test fun unknownVersionRejected() {
        val json = PlanTemplateCodec.encode(valid()).replace("\"v\":1", "\"v\":2")
        val r = PlanTemplateCodec.decode(json)
        assertTrue(r is DecodeResult.Err)
        assertTrue((r as DecodeResult.Err).message.contains("surum", ignoreCase = true))
        assertTrue(PlanTemplateCodec.decode("{\"days\":[]}") is DecodeResult.Err)
    }

    @Test fun malformedJsonRejected() {
        assertTrue(PlanTemplateCodec.decode("") is DecodeResult.Err)
        assertTrue(PlanTemplateCodec.decode("{") is DecodeResult.Err)
        assertTrue(PlanTemplateCodec.decode("[1,2]") is DecodeResult.Err)
        assertTrue(PlanTemplateCodec.decode("{\"v\":1,\"days\":\"x\"}") is DecodeResult.Err)
        // sayi yerine metin
        val bad = PlanTemplateCodec.encode(withEx(ex())).replace("\"sets\":3", "\"sets\":\"3\"")
        assertTrue(PlanTemplateCodec.decode(bad) is DecodeResult.Err)
        val badType = PlanTemplateCodec.encode(valid()).replace("DINLENME", "KOSU")
        assertTrue(PlanTemplateCodec.decode(badType) is DecodeResult.Err)
    }

    // --- hazir sablonlar ---
    @Test fun builtInsAreValidAndNamedInCatalog() {
        assertEquals(4, BuiltInTemplates.all.size)
        assertEquals(BuiltInTemplates.all.size, BuiltInTemplates.all.map { it.id }.toSet().size)
        BuiltInTemplates.all.forEach { t ->
            assertNull(t.name, PlanTemplateCodec.validate(t.data))
            assertTrue(t.name, t.description.isNotBlank() && t.description.length <= 120)
            assertTrue(t.name, t.name.length <= PlanTemplateLogic.MAX_NAME)
            t.data.days.flatMap { it.exercises }.forEach { e ->
                val def = ExerciseCatalog.all.firstOrNull { it.name == e.name }
                assertNotNull("${t.name}: katalogda yok: ${e.name}", def)
                assertEquals(def!!.group.name, e.muscleGroup)
            }
            // JSON turu de saglam
            assertEquals(DecodeResult.Ok(t.data), PlanTemplateCodec.decode(PlanTemplateCodec.encode(t.data)))
        }
    }

    @Test fun upperLowerMachineIsIdenticalToDefaultPlan() {
        val a = BuiltInTemplates.byId("upper_lower_machine")!!
        val (days, exs) = PlanTemplateLogic.toPlan(a.data)
        assertEquals(DefaultPlan.days, days)
        assertEquals(DefaultPlan.exercises, exs)
    }

    @Test fun fullBodyShape() {
        val t = BuiltInTemplates.byId("full_body_3")!!.data
        assertEquals(listOf(1, 3, 5), t.days.filter { it.type == PlanDayType.AGIRLIK }.map { it.weekday })
        assertEquals(listOf(2, 4, 6, 7), t.days.filter { it.type == PlanDayType.DINLENME }.map { it.weekday })
        t.days.filter { it.type == PlanDayType.AGIRLIK }.forEach { d ->
            val groups = d.exercises.map { it.muscleGroup }.toSet()
            assertTrue("${d.title}: ${groups}", groups.containsAll(setOf("BACAK", "GOGUS", "SIRT", "OMUZ")))
            assertTrue(d.exercises.all { it.sets == 3 && it.reps in 8..30 })
        }
    }

    @Test fun pushPullLegsShape() {
        val t = BuiltInTemplates.byId("push_pull_legs_3")!!.data
        assertEquals(listOf(1, 3, 5), t.days.filter { it.type == PlanDayType.AGIRLIK }.map { it.weekday })
        assertTrue(t.days.first { it.weekday == 5 }.exercises.all { it.muscleGroup == "BACAK" })
        assertTrue(t.days.first { it.weekday == 3 }.exercises.any { it.name == "Lat pulldown" })
    }

    @Test fun postureTemplateEmphasisesPostureOnUpperDays() {
        val t = BuiltInTemplates.byId("upper_lower_posture")!!.data
        assertEquals(listOf(PlanDayType.AGIRLIK, PlanDayType.AGIRLIK, PlanDayType.YUZME, PlanDayType.AGIRLIK,
            PlanDayType.AGIRLIK, PlanDayType.YUZME, PlanDayType.DINLENME), t.days.map { it.type })
        listOf(1, 4).forEach { wd ->
            val names = t.days.first { it.weekday == wd }.exercises.map { it.name }
            assertTrue(names.containsAll(listOf("Face pull", "Reverse pec deck", "Seated cable row")))
            assertTrue(t.days.first { it.weekday == wd }.exercises.filter { it.name != "Seated cable row" && it.posture }.size == 2)
        }
    }

    @Test fun statsCounts() {
        val a = BuiltInTemplates.byId("upper_lower_machine")!!.data
        assertEquals(4, a.weightDays); assertEquals(2, a.swimDays); assertEquals(17, a.exerciseCount)
        assertFalse(BuiltInTemplates.all.any { it.data.weightDays == 0 })
    }
}
