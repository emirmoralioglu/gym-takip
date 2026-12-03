package com.emir.gym.data

/**
 * Hareket adi -> assets/exercise_img altindaki resim dosyasi (free-exercise-db, Unlicense; bkz. THIRD_PARTY.md).
 * Eslesmeyen (or. kullanicinin ozel) hareket null doner; UI yer tutucu ikon gosterir.
 */
object ExerciseImages {
    const val ASSET_DIR = "exercise_img"

    private val FILES: Map<String, String> = mapOf(
        "Bench press" to "bench_press.webp",
        "Incline bench press" to "incline_bench_press.webp",
        "Dumbbell bench press" to "dumbbell_bench_press.webp",
        "Incline dumbbell press" to "incline_dumbbell_press.webp",
        "Dumbbell fly" to "dumbbell_fly.webp",
        "Cable crossover" to "cable_crossover.webp",
        "Push-up" to "push_up.webp",
        "Parallel bar dips" to "parallel_bar_dips.webp",
        "Chest press machine" to "chest_press_machine.webp",
        "Incline chest press machine" to "incline_chest_press_machine.webp",
        "Deadlift" to "deadlift.webp",
        "Lat pulldown" to "lat_pulldown.webp",
        "Pull-up" to "pull_up.webp",
        "Barbell row" to "barbell_row.webp",
        "One-arm dumbbell row" to "one_arm_dumbbell_row.webp",
        "Seated cable row" to "seated_cable_row.webp",
        "T-bar row" to "t_bar_row.webp",
        "Back extension" to "back_extension.webp",
        "Overhead press" to "overhead_press.webp",
        "Dumbbell shoulder press" to "dumbbell_shoulder_press.webp",
        "Lateral raise" to "lateral_raise.webp",
        "Front raise" to "front_raise.webp",
        "Rear delt fly" to "rear_delt_fly.webp",
        "Face pull" to "face_pull.webp",
        "Shrug" to "shrug.webp",
        "Shoulder press machine" to "shoulder_press_machine.webp",
        "Reverse pec deck" to "reverse_pec_deck.webp",
        "Barbell curl" to "barbell_curl.webp",
        "Dumbbell curl" to "dumbbell_curl.webp",
        "Hammer curl" to "hammer_curl.webp",
        "Preacher curl" to "preacher_curl.webp",
        "Triceps pushdown" to "triceps_pushdown.webp",
        "Skull crusher" to "skull_crusher.webp",
        "Overhead triceps extension" to "overhead_triceps_extension.webp",
        "Bench dips" to "bench_dips.webp",
        "Squat" to "squat.webp",
        "Front squat" to "front_squat.webp",
        "Leg press" to "leg_press.webp",
        "Romanian deadlift" to "romanian_deadlift.webp",
        "Lunge" to "lunge.webp",
        "Bulgarian split squat" to "bulgarian_split_squat.webp",
        "Leg extension" to "leg_extension.webp",
        "Leg curl" to "leg_curl.webp",
        "Calf raise" to "calf_raise.webp",
        "Hip thrust" to "hip_thrust.webp",
        "Hack squat" to "hack_squat.webp",
        "Hip abduction" to "hip_abduction.webp",
        "Crunch" to "crunch.webp",
        "Plank" to "plank.webp",
        "Leg raise" to "leg_raise.webp",
        "Reverse crunch" to "reverse_crunch.webp",
        "Cable crunch" to "cable_crunch.webp",
        "Russian twist" to "russian_twist.webp",
        "Ab wheel" to "ab_wheel.webp",
        "Treadmill" to "treadmill.webp",
        "Cycling" to "cycling.webp",
        "Elliptical" to "elliptical.webp",
        "Rowing machine" to "rowing_machine.webp",
        "Jump rope" to "jump_rope.webp",
        "Walking" to "walking.webp",
    ).entries.associate { (name, file) -> ExerciseCatalog.key(name) to file }

    /** Ad (buyuk/kucuk harf, bosluk, eski Turkce adlar tolere edilir) -> dosya adi; yoksa null. */
    fun fileFor(name: String): String? = FILES[ExerciseCatalog.key(name)]

    /** Asset yolu ("exercise_img/bench_press.webp") ya da null. */
    fun assetPath(name: String): String? = fileFor(name)?.let { "$ASSET_DIR/$it" }

    /** Tum eslesmeler (test icin): katalog adi -> dosya. */
    val allFiles: Collection<String> get() = FILES.values
}
