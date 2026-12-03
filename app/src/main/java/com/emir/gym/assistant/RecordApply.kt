package com.emir.gym.assistant

import android.content.Context
import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.CustomExercise
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.Meal
import com.emir.gym.data.MealType
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate

/**
 * Antrenman kaydi duzeltme/silme koprusu. GERCEK uygulamada ViewModel'in korumali yollarina (deletedIds, bekleyen duzenleme
 * isleri, isBoundTo baglari, rekor bildirimi) gider; asistan antrenman kaydina DOGRUDAN DAO ile dokunmaz.
 */
interface WorkoutMutator {
    /** Kaydi gunceller (rekor bildirimi dahil). Basarisizsa istisna atar (onay geri alinir). */
    suspend fun update(entry: WorkoutEntry)

    /** Kaydi siler (satir baglantisi kopar). Basarisizsa istisna atar. */
    suspend fun delete(entry: WorkoutEntry)
}

/** Antrenman disindaki kayitlarin okuma/yazma yuzeyi (Room + yan etkiler). Saf birim testlerde sahte uygulama kullanilir. */
interface RecordGateway {
    suspend fun workout(id: Long): WorkoutEntry?
    suspend fun meal(id: Long): Meal?
    suspend fun water(id: Long): WaterLog?
    suspend fun activity(id: Long): ActivityLog?
    suspend fun weight(epochDay: Long): BodyWeight?
    suspend fun measurement(epochDay: Long): BodyMeasurement?
    suspend fun customExercises(): List<CustomExercise>

    suspend fun saveMeal(m: Meal)
    suspend fun deleteMeal(m: Meal)
    suspend fun saveWater(w: WaterLog)
    suspend fun deleteWater(w: WaterLog)
    suspend fun saveActivity(a: ActivityLog)
    suspend fun deleteActivity(a: ActivityLog)
    suspend fun saveWeight(w: BodyWeight)
    suspend fun deleteWeight(w: BodyWeight)
    suspend fun saveMeasurement(m: BodyMeasurement)
    suspend fun deleteMeasurement(m: BodyMeasurement)

    /** Kayit degisti (onay islemi commit edildikten SONRA): widget yenilenir; WidgetUpdater kalici su takibi bildirimini de tazeler. */
    fun changed()
}

/** Gercek uygulama: ViewModel'deki yazma/silme fonksiyonlariyla AYNI DAO cagrilari (+ widget yenileme). */
class RoomRecordGateway(private val db: AppDatabase, private val app: Context? = null) : RecordGateway {
    private val tracking get() = db.trackingDao()

    override suspend fun workout(id: Long) = db.workoutDao().byId(id)
    override suspend fun meal(id: Long) = tracking.mealById(id)
    override suspend fun water(id: Long) = tracking.waterById(id)
    override suspend fun activity(id: Long) = tracking.activityById(id)
    override suspend fun weight(epochDay: Long) = tracking.bodyWeightOn(epochDay)
    override suspend fun measurement(epochDay: Long) = db.bodyMeasurementDao().on(epochDay)
    override suspend fun customExercises() = db.workoutDao().getCustom()

    override suspend fun saveMeal(m: Meal) { tracking.upsertMeal(m) }
    override suspend fun deleteMeal(m: Meal) = tracking.deleteMeal(m)
    override suspend fun saveWater(w: WaterLog) { tracking.upsertWater(w) }
    override suspend fun deleteWater(w: WaterLog) = tracking.deleteWater(w)
    override suspend fun saveActivity(a: ActivityLog) { tracking.upsertActivity(a) }
    override suspend fun deleteActivity(a: ActivityLog) = tracking.deleteActivity(a)
    override suspend fun saveWeight(w: BodyWeight) = tracking.upsertBodyWeight(w)
    override suspend fun deleteWeight(w: BodyWeight) = tracking.deleteBodyWeight(w)
    override suspend fun saveMeasurement(m: BodyMeasurement) = db.bodyMeasurementDao().upsert(m)
    override suspend fun deleteMeasurement(m: BodyMeasurement) = db.bodyMeasurementDao().delete(m)

    override fun changed() { app?.let { com.emir.gym.widget.WidgetUpdater.requestUpdate(it) } }
}

/**
 * Duzeltme/silme onerilerinin yazicisi; diger turleri [base]'e birakir. Onay aninda kaydi YENIDEN okur: yoksa ya da imzasi
 * oneri anindakiyle ayni degilse [RecordStale] atar (hicbir sey yazilmaz). Degerler ve tarih yeniden dogrulanir.
 * Antrenman kaydina yalnizca [workout] kopru uzerinden dokunulur; kopru yoksa reddedilir (DAO'ya dusmez).
 */
class RecordChangeWriter(
    private val base: RecordWriter,
    private val gw: RecordGateway,
    private val workout: WorkoutMutator?,
    private val today: () -> LocalDate = { LocalDate.now() },
) : RecordWriter {
    override suspend fun recordNote(p: ActionPayload): String? = if (p is EditRecord || p is DeleteRecord) null else base.recordNote(p)

    override suspend fun write(p: ActionPayload): String = when (p) {
        is EditRecord -> edit(p)
        is DeleteRecord -> delete(p)
        else -> base.write(p)
    }

    private class Loaded(val snap: RecSnap, val entity: Any)

    private suspend fun load(kind: RecordKind, id: Long): Loaded? = when (kind) {
        RecordKind.WORKOUT -> gw.workout(id)?.let { Loaded(RecSnaps.of(it), it) }
        RecordKind.MEAL -> gw.meal(id)?.let { Loaded(RecSnaps.of(it), it) }
        RecordKind.WATER -> gw.water(id)?.let { Loaded(RecSnaps.of(it), it) }
        RecordKind.ACTIVITY -> gw.activity(id)?.let { Loaded(RecSnaps.of(it), it) }
        RecordKind.WEIGHT -> gw.weight(id)?.let { Loaded(RecSnaps.of(it), it) }
        RecordKind.MEASUREMENT -> gw.measurement(id)?.let { Loaded(RecSnaps.of(it), it) }
    }

    /** Kayit hala var ve oneri anindaki imzayla AYNI mi; degilse hicbir sey yapilmaz. */
    private suspend fun verified(kind: RecordKind, id: Long, signature: String): Loaded {
        val cur = load(kind, id) ?: throw RecordStale()
        if (cur.snap.signature != signature) throw RecordStale()
        return cur
    }

    private fun mutator(): WorkoutMutator = workout ?: throw WriteRejected("Antrenman kaydı bu bağlamda değiştirilemez.")

    /** Kopru "mesgul" derse mesaj kullaniciya kalir (genel 'Kaydedilemedi.' yerine). */
    private inline fun <T> viaBridge(block: () -> T): T = try { block() } catch (e: com.emir.gym.ui.SetRowsCore.WorkoutBusyException) {
        throw WriteRejected((e.message ?: "Kayıt şu an değiştirilemiyor") + ".")
    }

    override suspend fun afterCommit(p: ActionPayload) { if (p is EditRecord || p is DeleteRecord) gw.changed() }

    private suspend fun edit(p: EditRecord): String {
        val cur = verified(p.kind, p.recordId, p.signature)
        val chk = when (val c = RecordRules.check(cur.snap, p.changes, today())) {
            is RecordRules.Check.Bad -> throw WriteRejected(c.msg.replaceFirstChar { it.uppercase() } + ".")
            is RecordRules.Check.Ok -> c
        }
        val f = chk.merged.fields
        fun s(n: String) = f.getValue(n)
        val day = LocalDate.parse(s("date")).toEpochDay()
        // Kilo / olcu: gunde tek kayit; tarih degisimi baska bir kaydin ustune yazamaz.
        val moved = RecordRules.dateCollides(p.kind) && day != p.recordId
        if (moved) {
            val taken = if (p.kind == RecordKind.WEIGHT) gw.weight(day) != null else gw.measurement(day) != null
            if (taken) throw WriteRejected("O güne kayıtlı bir kayıt var (günde tek kayıt); üzerine yazılmaz.")
        }
        // YALNIZCA degisen alanlar yazilir; degismeyenler kayittaki TAM degerle kalir (goruntudeki yuvarlanmis metin yazilmaz).
        fun ch(n: String) = n in chk.changes
        when (p.kind) {
            RecordKind.WORKOUT -> {
                val old = cur.entity as WorkoutEntry
                var e = old.copy(
                    epochDay = if (ch("date")) day else old.epochDay,
                    exercise = if (ch("exercise")) s("exercise") else old.exercise,
                    sets = if (ch("sets")) s("sets").toInt() else old.sets,
                    reps = if (ch("reps")) s("reps").toInt() else old.reps,
                    weightKg = if (ch("weight_kg")) s("weight_kg").toDouble() else old.weightKg,
                    note = if (ch("note")) s("note") else old.note,
                )
                if (ch("exercise")) e = e.copy(muscleGroup = ExerciseCatalog.groupOfName(e.exercise, gw.customExercises())?.name.orEmpty())
                viaBridge { mutator().update(e) }
            }
            RecordKind.MEAL -> {
                val old = cur.entity as Meal
                gw.saveMeal(
                    old.copy(
                        epochDay = if (ch("date")) day else old.epochDay,
                        mealType = if (ch("meal_type")) MealType.entries.first { RecSnaps.mealKey(it) == s("meal_type") } else old.mealType,
                        description = if (ch("description")) s("description") else old.description,
                        proteinG = if (ch("protein_g")) s("protein_g").toDouble() else old.proteinG,
                        calories = if (ch("calories_kcal")) s("calories_kcal").toInt() else old.calories,
                        carbsG = if (ch("carbs_g")) s("carbs_g").toDouble() else old.carbsG,
                        fatG = if (ch("fat_g")) s("fat_g").toDouble() else old.fatG,
                    )
                )
            }
            RecordKind.WATER -> {
                val old = cur.entity as WaterLog
                gw.saveWater(old.copy(epochDay = if (ch("date")) day else old.epochDay, ml = if (ch("ml")) s("ml").toInt() else old.ml))
            }
            RecordKind.ACTIVITY -> {
                val old = cur.entity as ActivityLog
                gw.saveActivity(
                    old.copy(
                        epochDay = if (ch("date")) day else old.epochDay,
                        minutes = if (ch("minutes")) s("minutes").toInt() else old.minutes,
                        distanceM = if (ch("distance_m")) s("distance_m").toInt() else old.distanceM,
                        note = if (ch("note")) s("note") else old.note,
                    )
                )
            }
            RecordKind.WEIGHT -> {
                val old = cur.entity as BodyWeight
                if (moved) gw.deleteWeight(old)
                gw.saveWeight(BodyWeight(day, if (ch("kg")) s("kg").toDouble() else old.kg))
            }
            RecordKind.MEASUREMENT -> {
                val old = cur.entity as BodyMeasurement
                if (moved) gw.deleteMeasurement(old)
                gw.saveMeasurement(
                    BodyMeasurement(
                        day, if (ch("waist_cm")) s("waist_cm").toDouble() else old.waistCm,
                        if (ch("neck_cm")) s("neck_cm").toDouble() else old.neckCm,
                        if (ch("hip_cm")) s("hip_cm").toDouble() else old.hipCm,
                    )
                )
            }
        }
        return "edit:${p.kind.key}:${p.recordId}"
    }

    private suspend fun delete(p: DeleteRecord): String {
        val cur = verified(p.kind, p.recordId, p.signature)
        when (p.kind) {
            RecordKind.WORKOUT -> viaBridge { mutator().delete(cur.entity as WorkoutEntry) }
            RecordKind.MEAL -> gw.deleteMeal(cur.entity as Meal)
            RecordKind.WATER -> gw.deleteWater(cur.entity as WaterLog)
            RecordKind.ACTIVITY -> gw.deleteActivity(cur.entity as ActivityLog)
            RecordKind.WEIGHT -> gw.deleteWeight(cur.entity as BodyWeight)
            RecordKind.MEASUREMENT -> gw.deleteMeasurement(cur.entity as BodyMeasurement)
        }
        return "delete:${p.kind.key}:${p.recordId}"
    }
}
