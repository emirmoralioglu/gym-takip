package com.emir.gym.workout

import com.emir.gym.data.EntryForm
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.FormResult
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.FolderLogic

/**
 * Antrenman oturumu durumu (SharedPreferences'ta saklanir). [seq] her anlamli degisimde artar:
 * bildirim eylemleri bu degeri tasir, eslesmeyen (eski/cift dokunus) eylem yok sayilir.
 * [skipped]: atlanan hareketlerin ExerciseCatalog.key degerleri (veri yazilmaz).
 */
data class SessionState(
    val active: Boolean = false,
    val epochDay: Long = 0,
    val weekday: Int = 0,
    val seq: Long = 0,
    val startedAtMs: Long = 0,
    val lastEventMs: Long = 0,
    val skipped: Set<String> = emptySet(),
)

/** Antrenman modunun saf cekirdegi (Android'siz): siradaki set, kg cozumu, eylem kararlari. */
object WorkoutModeCore {
    const val AUTO_END_MS = 4L * 60 * 60 * 1000

    enum class ActionKind { SET_DONE, SKIP, ADD30, FINISH, OPEN_APP }

    /** Siradaki set. [kg] null = bilinmiyor (sessiz 0 kg yazilmaz). */
    data class Ready(val exercise: PlanExercise, val setNumber: Int, val totalSets: Int, val kg: Double?, val reps: Int)

    sealed interface Next {
        data class Pending(val ready: Ready) : Next
        data object AllDone : Next
        /** Bugun planda hareket yok (yuzme/dinlenme gunu ya da bos plan). */
        data object NoWorkout : Next
    }

    /** Oturum yalniz agirlik gunu ve en az bir hareket varken baslatilabilir. */
    fun startable(day: PlanDay?, exercises: List<PlanExercise>): Boolean =
        day?.type == PlanDayType.AGIRLIK && exercises.isNotEmpty()

    /** O hareket icin kg: bugunku son kayit (kg>0), yoksa gecmisteki son kg (kg>0); yoksa null. */
    fun resolveKg(name: String, entries: List<WorkoutEntry>, epochDay: Long): Double? {
        val k = ExerciseCatalog.key(name)
        val today = entries.filter { it.epochDay == epochDay && it.weightKg > 0.0 && ExerciseCatalog.key(it.exercise) == k }
            .maxByOrNull { it.id }
        return today?.weightKg ?: FolderLogic.lastKg(name, entries, epochDay)
    }

    /** Planin hareketlerini sirayla gezer; yapilan set sayisi (toplu kayitlar dahil) plana ulasmayan ilk hareket. */
    fun next(plan: List<PlanExercise>, entries: List<WorkoutEntry>, epochDay: Long, skipped: Set<String>): Next {
        if (plan.isEmpty()) return Next.NoWorkout
        for (ex in plan) {
            val k = ExerciseCatalog.key(ex.name)
            if (k in skipped) continue
            val done = entries.filter { it.epochDay == epochDay && ExerciseCatalog.key(it.exercise) == k }.sumOf { it.sets }
            if (done >= ex.sets) continue
            return Next.Pending(Ready(ex, done + 1, ex.sets, resolveKg(ex.name, entries, epochDay), ex.targetReps))
        }
        return Next.AllDone
    }

    /** Bildirim eylemleri (en cok 3). */
    fun actions(next: Next, resting: Boolean): List<ActionKind> = when (next) {
        is Next.Pending -> {
            val first = if (next.ready.kg == null) ActionKind.OPEN_APP else ActionKind.SET_DONE
            listOf(first, if (resting) ActionKind.ADD30 else ActionKind.SKIP, ActionKind.FINISH)
        }
        Next.AllDone -> listOf(ActionKind.FINISH, ActionKind.OPEN_APP)
        Next.NoWorkout -> listOf(ActionKind.FINISH)
    }

    sealed interface SetDecision {
        /** Eski/cift eylem ya da oturum yok: hicbir sey yapma. */
        data object Ignore : SetDecision
        /** kg bilinmiyor: yazma, kullanici uygulamada girsin. */
        data object NeedKg : SetDecision
        /** Yapilacak set kalmadi. */
        data object NothingLeft : SetDecision
        data class Write(val entry: WorkoutEntry, val ready: Ready) : SetDecision
        /** Dogrulama basarisiz (mevcut EntryForm sinirlari). */
        data class Invalid(val message: String) : SetDecision
    }

    fun onSetDone(state: SessionState, eventSeq: Long, plan: List<PlanExercise>, entries: List<WorkoutEntry>): SetDecision {
        if (!state.active || eventSeq != state.seq) return SetDecision.Ignore
        val n = next(plan, entries, state.epochDay, state.skipped) as? Next.Pending ?: return SetDecision.NothingLeft
        val r = n.ready
        val kg = r.kg ?: return SetDecision.NeedKg
        return when (val f = EntryForm.parse(0, state.epochDay, r.exercise.name, "1", r.reps.toString(), FolderLogic.kgText(kg), "", r.exercise.muscleGroup)) {
            is FormResult.Ok -> SetDecision.Write(f.entry, r)
            is FormResult.Error -> SetDecision.Invalid(f.message)
        }
    }

    /** Yazma basarili: seq artar. */
    fun afterWrite(state: SessionState, nowMs: Long): SessionState = state.copy(seq = state.seq + 1, lastEventMs = nowMs)

    /** Hareketi atla: kalan setler yazilmadan atlanir. Gecersiz/eski eylemde ya da siradaki yoksa null. */
    fun onSkip(state: SessionState, eventSeq: Long, plan: List<PlanExercise>, entries: List<WorkoutEntry>, nowMs: Long): SessionState? {
        if (!state.active || eventSeq != state.seq) return null
        val n = next(plan, entries, state.epochDay, state.skipped) as? Next.Pending ?: return null
        return state.copy(
            seq = state.seq + 1, lastEventMs = nowMs,
            skipped = state.skipped + ExerciseCatalog.key(n.ready.exercise.name),
        )
    }

    /** +30 sn yalniz dinlenme varken ve seq eslesirse. */
    fun onAddRest(state: SessionState, eventSeq: Long, restRunning: Boolean, nowMs: Long): SessionState? {
        if (!state.active || eventSeq != state.seq || !restRunning) return null
        return state.copy(seq = state.seq + 1, lastEventMs = nowMs)
    }

    /** Gun degistiyse ya da son etkinlikten 4 saat gectiyse oturum kendiliginden biter. */
    fun shouldAutoEnd(state: SessionState, nowMs: Long, todayEpochDay: Long): Boolean =
        state.active && (state.epochDay != todayEpochDay || nowMs - state.lastEventMs >= AUTO_END_MS)

    /** Bildirim icerigi anahtari: degisince seq artar (uygulamadan yazilan set vb. eski bildirim eylemini gecersiz kilar). */
    fun contentKey(next: Next, resting: Boolean): String = when (next) {
        is Next.Pending -> "p|${ExerciseCatalog.key(next.ready.exercise.name)}|${next.ready.setNumber}|${next.ready.kg}|$resting"
        Next.AllDone -> "done|$resting"
        Next.NoWorkout -> "none"
    }
}
