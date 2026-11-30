package com.emir.gym.workout

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.emir.gym.R
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.RestTimer
import com.emir.gym.data.Records
import com.emir.gym.rest.PrefsEndStore
import com.emir.gym.rest.RestController
import com.emir.gym.rest.SystemAlarmScheduler
import com.emir.gym.ui.FolderLogic
import com.emir.gym.widget.WidgetUpdater
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

private const val TAG = "WorkoutAction"

/**
 * Uygulama sureci canliyken ViewModel'in dinlenme sayaci buraya kayit olur: bildirimden gelen baslat/+30
 * ayni sayaca gider (iki ayri sayac birbirinin kaydini silmesin). Surec yeni ise yalnizca kayit + alarm kurulur;
 * bitisi RestAlarmReceiver bildirir (mevcut yol).
 */
object RestBridge {
    @Volatile var controller: RestController? = null

    /** Calisan dinlenmenin bitisi (ms) ya da null. */
    fun runningEnd(ctx: Context, nowMs: Long = System.currentTimeMillis()): Long? =
        PrefsEndStore(ctx).get()?.takeIf { it > nowMs }

    fun start(ctx: Context, seconds: Int, nowMs: Long = System.currentTimeMillis()) {
        val s = seconds.coerceIn(1, RestTimer.MAX_SECONDS)
        val c = controller
        if (c != null) { c.start(s); return }
        val end = nowMs + s * 1000L
        PrefsEndStore(ctx).put(end)
        SystemAlarmScheduler(ctx).sync(end)
    }

    /** Calisan dinlenmeye saniye ekler; calisan yoksa false. */
    fun add(ctx: Context, seconds: Int, nowMs: Long = System.currentTimeMillis()): Boolean {
        val end = runningEnd(ctx, nowMs) ?: return false
        val c = controller
        if (c != null) { c.add(seconds); return true }
        val newEnd = end + seconds * 1000L
        PrefsEndStore(ctx).put(newEnd)
        SystemAlarmScheduler(ctx).sync(newEnd)
        return true
    }
}

/** Bildirim eylemleri (exported=false). goAsync + IO; her durumda finish. */
class WorkoutActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val act = intent.action ?: return
        if (act !in ACTIONS) return
        val seq = intent.getLongExtra(EXTRA_SEQ, -1L)
        val app = context.applicationContext
        val pr = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { WorkoutActions.handle(app, act, seq) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Log.w(TAG, "antrenman eylemi islenemedi", e)
            } finally { pr?.finish() }
        }
    }

    companion object {
        const val ACTION_SET_DONE = "com.emir.gym.WORKOUT_SET_DONE"
        const val ACTION_SKIP = "com.emir.gym.WORKOUT_SKIP"
        const val ACTION_ADD30 = "com.emir.gym.WORKOUT_ADD30"
        const val ACTION_FINISH = "com.emir.gym.WORKOUT_FINISH"
        const val EXTRA_SEQ = "seq"
        private val ACTIONS = setOf(ACTION_SET_DONE, ACTION_SKIP, ACTION_ADD30, ACTION_FINISH)
    }
}

enum class ActionOutcome { IGNORED, WROTE, NEEDS_APP, NOTHING_LEFT, SKIPPED, REST_ADDED, FINISHED, FAILED }

object WorkoutActions {
    private const val ADD_SECONDS = 30

    /**
     * Eylemi isler. Tum okuma-karar-yazma kilit altindadir; eylemin seq degeri oturumdakiyle eslesmezse yok sayilir.
     * Yazma hatasi sessiz yutulmaz: bildirimde 'Kaydedilemedi' notu gosterilir ve seq artmaz (yeniden denenebilir).
     */
    suspend fun handle(
        ctx: Context, action: String, seq: Long,
        nowMs: Long = System.currentTimeMillis(), today: Long = LocalDate.now().toEpochDay(),
    ): ActionOutcome = WorkoutModeNotifier.lock.withLock {
        val session = WorkoutSession(ctx)
        val state = session.load()
        if (!state.active) { WorkoutModeNotifier.cancel(ctx); return@withLock ActionOutcome.IGNORED }
        if (WorkoutModeCore.shouldAutoEnd(state, nowMs, today)) {
            session.end(); WorkoutModeNotifier.cancel(ctx); WidgetUpdater.requestUpdate(ctx)
            return@withLock ActionOutcome.IGNORED
        }
        if (action == WorkoutActionReceiver.ACTION_FINISH) {
            // Dinlenme sayacina dokunulmaz.
            session.end(); WorkoutModeNotifier.cancel(ctx); WidgetUpdater.requestUpdate(ctx)
            return@withLock ActionOutcome.FINISHED
        }
        val db = AppDatabase.get(ctx)
        val entries = db.workoutDao().observeAll().first()
        val plan = PlanLogic.planOf(state.weekday, db.planDao().observeDays().first(), db.planDao().observeExercises().first())
            ?.exercises.orEmpty()

        when (action) {
            WorkoutActionReceiver.ACTION_SET_DONE -> when (val d = WorkoutModeCore.onSetDone(state, seq, plan, entries)) {
                WorkoutModeCore.SetDecision.Ignore -> ActionOutcome.IGNORED
                WorkoutModeCore.SetDecision.NeedKg -> {
                    // kg bilinmiyor: hicbir sey yazilmaz; bildirim 'Agirligi uygulamada gir' durumunda kalir.
                    WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today)
                    ActionOutcome.NEEDS_APP
                }
                WorkoutModeCore.SetDecision.NothingLeft -> {
                    WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today)
                    ActionOutcome.NOTHING_LEFT
                }
                is WorkoutModeCore.SetDecision.Invalid -> fail(ctx, session, state, nowMs, today)
                is WorkoutModeCore.SetDecision.Write -> {
                    val id = try {
                        db.workoutDao().upsert(d.entry)
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        Log.w(TAG, "set kaydi yazilamadi", e)
                        return@withLock fail(ctx, session, state, nowMs, today)
                    }
                    val rec = Records.check(entries, d.entry.copy(id = id))
                    val newState = WorkoutModeCore.afterWrite(state, nowMs)
                    session.save(newState)
                    val sec = d.ready.exercise.restSeconds
                    if (sec > 0) RestBridge.start(ctx, sec, nowMs)
                    // Not, yazimdan sonraki icerik anahtarina baglanir (sonraki durum degisince kaybolur).
                    session.lastKey = null
                    refreshWithNote(ctx, session, newState, rec?.let { ctx.getString(R.string.workout_record_note, it.exercise) }, nowMs, today)
                    WidgetUpdater.requestUpdate(ctx)
                    ActionOutcome.WROTE
                }
            }
            WorkoutActionReceiver.ACTION_SKIP -> {
                val s = WorkoutModeCore.onSkip(state, seq, plan, entries, nowMs) ?: return@withLock ActionOutcome.IGNORED
                session.save(s)
                WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today)
                WidgetUpdater.requestUpdate(ctx)
                ActionOutcome.SKIPPED
            }
            WorkoutActionReceiver.ACTION_ADD30 -> {
                val running = RestBridge.runningEnd(ctx, nowMs) != null
                val s = WorkoutModeCore.onAddRest(state, seq, running, nowMs) ?: return@withLock ActionOutcome.IGNORED
                RestBridge.add(ctx, ADD_SECONDS, nowMs)
                session.save(s)
                WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today)
                ActionOutcome.REST_ADDED
            }
            else -> ActionOutcome.IGNORED
        }
    }

    /** Yazma basarisiz: bildirimde not; seq ayni kalir. */
    private suspend fun fail(ctx: Context, session: WorkoutSession, state: SessionState, nowMs: Long, today: Long): ActionOutcome {
        refreshWithNote(ctx, session, state, ctx.getString(R.string.workout_save_failed), nowMs, today)
        return ActionOutcome.FAILED
    }

    /** Bildirimi yeniler ve [note]'u yenilenen icerik anahtarina baglar. */
    private suspend fun refreshWithNote(ctx: Context, session: WorkoutSession, state: SessionState, note: String?, nowMs: Long, today: Long) {
        if (note == null) { WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today); return }
        // Once yenile (anahtar belirlenir), sonra notu o anahtara bagla ve bir kez daha yenile.
        WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today)
        val key = session.lastKey ?: return
        session.setNote(note, key)
        WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today)
    }

    /** Uygulama on plana gelince / ViewModel gozleminde: otomatik bitis denetimi ve bildirim yenileme. */
    suspend fun syncFromApp(ctx: Context) {
        if (!WorkoutSession(ctx).load().active) { WorkoutModeNotifier.cancel(ctx); return }
        WorkoutModeNotifier.refresh(ctx, bumpOnChange = true)
    }

    /** Antrenmani baslatir (tek durum + bildirim). */
    suspend fun start(ctx: Context, weekday: Int, nowMs: Long = System.currentTimeMillis(), today: Long = LocalDate.now().toEpochDay()) {
        WorkoutModeNotifier.lock.withLock {
            WorkoutSession(ctx).start(today, weekday, nowMs)
            WorkoutModeNotifier.refreshLocked(ctx, false, nowMs, today)
        }
        WidgetUpdater.requestUpdate(ctx)
    }

    /** Uygulamadan bitir: oturum kapanir, bildirim kalkar; dinlenme sayacina dokunulmaz. */
    suspend fun finish(ctx: Context) {
        WorkoutModeNotifier.lock.withLock {
            WorkoutSession(ctx).end()
            WorkoutModeNotifier.cancel(ctx)
        }
        WidgetUpdater.requestUpdate(ctx)
    }
}
