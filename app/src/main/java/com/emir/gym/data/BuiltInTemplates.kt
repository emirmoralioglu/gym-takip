package com.emir.gym.data

/** Kodda sabit, surumlu hazir program. Silinemez/degistirilemez; uygulanirken kopyalanir. */
data class BuiltInTemplate(
    val id: String,
    val version: Int,
    val name: String,
    val description: String,
    val data: TemplateData,
)

object BuiltInTemplates {
    private const val REST_NOTE = "Uyku ve beslenme günü"
    private const val SAUNA_NOTE = "Sonrası: sauna 10-15 dk, duş 5 dk"

    /** Hareket adi katalogdan; kas grubu katalogdaki gruptan alinir. */
    private fun ex(
        name: String, reps: Int = 8, sets: Int = 3, rest: Int = 90, note: String = "", posture: Boolean = false,
    ): TemplateExercise {
        val group = ExerciseCatalog.all.firstOrNull { it.name == name }?.group
            ?: error("Katalogda olmayan hareket: $name")
        return TemplateExercise(name, group.name, sets, reps, rest, note, posture)
    }

    private fun weight(wd: Int, title: String, note: String, vararg ex: TemplateExercise) =
        TemplateDay(wd, PlanDayType.AGIRLIK, title, note, ex.toList())

    private fun rest(wd: Int, title: String = "Dinlenme") = TemplateDay(wd, PlanDayType.DINLENME, title, REST_NOTE, emptyList())

    private fun swim(wd: Int, title: String, note: String) = TemplateDay(wd, PlanDayType.YUZME, title, note, emptyList())

    /** (a) Varsayilan plan; DefaultPlan'den uretilir, boylece birebir ayni kalir. */
    private val upperLowerMachine = PlanTemplateLogic.fromPlan(DefaultPlan.days, DefaultPlan.exercises)

    private val fullBody = TemplateData(
        listOf(
            weight(
                1, "Full Body A", "Tüm vücut; ağır hareketlerde 2 dk dinlen",
                ex("Squat", reps = 8, rest = 120), ex("Bench press", reps = 8, rest = 120),
                ex("Lat pulldown", reps = 10), ex("Shoulder press machine", reps = 10), ex("Plank", reps = 30, note = "Her set yaklaşık 30 sn"),
            ),
            rest(2),
            weight(
                3, "Full Body B", "Tüm vücut; makine ağırlıklı",
                ex("Leg press", reps = 10), ex("Chest press machine", reps = 10),
                ex("Seated cable row", reps = 10), ex("Lateral raise", reps = 10), ex("Crunch", reps = 12),
            ),
            rest(4),
            weight(
                5, "Full Body C", "Tüm vücut; duruş hareketi dahil",
                ex("Romanian deadlift", reps = 8, rest = 120), ex("Incline chest press machine", reps = 10),
                ex("Lat pulldown", reps = 10), ex("Face pull", reps = 12, posture = true, note = "Rotator cuff + duruş"),
                ex("Plank", reps = 30, note = "Her set yaklaşık 30 sn"),
            ),
            rest(6),
            rest(7, "Tam dinlenme"),
        ),
    )

    private val pushPullLegs = TemplateData(
        listOf(
            weight(
                1, "Push (İtiş)", "Göğüs, omuz, arka kol",
                ex("Chest press machine"), ex("Incline chest press machine", reps = 10),
                ex("Shoulder press machine", reps = 10), ex("Lateral raise", reps = 12), ex("Triceps pushdown", reps = 12),
            ),
            rest(2),
            weight(
                3, "Pull (Çekiş)", "Sırt, arka omuz, ön kol",
                ex("Lat pulldown"), ex("Seated cable row", reps = 10),
                ex("Face pull", reps = 12, posture = true, note = "Rotator cuff + duruş"),
                ex("Reverse pec deck", reps = 12, posture = true, note = "Arka omuz + duruş"), ex("Hammer curl", reps = 12),
            ),
            rest(4),
            weight(
                5, "Legs (Bacak)", "Bacak ve baldır",
                ex("Leg press", reps = 10, rest = 120), ex("Romanian deadlift", reps = 8, rest = 120),
                ex("Leg extension", reps = 12), ex("Leg curl", reps = 12), ex("Calf raise", reps = 15),
            ),
            rest(6),
            rest(7, "Tam dinlenme"),
        ),
    )

    private fun defaultDay(wd: Int) = DefaultPlan.days.first { it.weekday == wd }
    private fun defaultLower(wd: Int): TemplateDay =
        upperLowerMachine.days.first { it.weekday == wd }

    private val upperLowerPosture = TemplateData(
        listOf(
            weight(
                1, "Upper A (duruş)", SAUNA_NOTE,
                ex("Chest press machine"), ex("Lat pulldown"),
                ex("Seated cable row", sets = 4, note = "Üst sırt, duruş için öncelik"),
                ex("Shoulder press machine"),
                ex("Face pull", reps = 12, posture = true, note = "Rotator cuff + duruş"),
                ex("Reverse pec deck", reps = 12, posture = true, note = "Arka omuz + duruş"),
            ),
            defaultLower(2),
            swim(3, defaultDay(3).title, defaultDay(3).note),
            weight(
                4, "Upper B (duruş)", SAUNA_NOTE,
                ex("Incline chest press machine"), ex("Lat pulldown"),
                ex("Seated cable row", sets = 4, note = "Üst sırt, duruş için öncelik"),
                ex("Lateral raise", reps = 12),
                ex("Face pull", reps = 12, posture = true, note = "Rotator cuff + duruş"),
                ex("Reverse pec deck", reps = 12, posture = true, note = "Arka omuz + duruş"),
            ),
            defaultLower(5),
            swim(6, defaultDay(6).title, defaultDay(6).note),
            rest(7, defaultDay(7).title),
        ),
    )

    val all: List<BuiltInTemplate> = listOf(
        BuiltInTemplate(
            "upper_lower_machine", 1, "Upper/Lower 4 gün (makine)",
            "Haftada 4 gün ağırlık, 2 gün yüzme; makine ağırlıklı. Uygulamanın varsayılan planı.",
            upperLowerMachine,
        ),
        BuiltInTemplate(
            "full_body_3", 1, "Full Body 3 gün",
            "Haftada 3 gün, tüm vücut; yeni başlayanlar ve yoğun programı olanlar için.",
            fullBody,
        ),
        BuiltInTemplate(
            "push_pull_legs_3", 1, "Push/Pull/Legs 3 gün",
            "Haftada 3 gün: itiş, çekiş ve bacak günleri; her kas grubuna ayrı gün.",
            pushPullLegs,
        ),
        BuiltInTemplate(
            "upper_lower_posture", 1, "Üst/Alt + yüzme (duruş odaklı)",
            "4 gün ağırlık, 2 gün yüzme; üst günlerde sırt ve arka omuz vurgusu, duruş için.",
            upperLowerPosture,
        ),
    )

    fun byId(id: String): BuiltInTemplate? = all.firstOrNull { it.id == id }
}
