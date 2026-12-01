package com.emir.gym.reminder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.room.withTransaction
import com.emir.gym.data.AppDatabase
import com.emir.gym.ui.UndoStore
import com.emir.gym.ui.UndoToken
import com.emir.gym.ui.WaterUndoLogic
import com.emir.gym.widget.WidgetUpdater
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Bildirimden eklenen son kaydin belirteci (water_actions prefs; 'last' anahtarindan ayri). */
class PrefsUndoStore(ctx: Context) : UndoStore {
    private val p = ctx.getSharedPreferences("water_actions", Context.MODE_PRIVATE)
    override fun get(): UndoToken? =
        if (p.contains("undo_token") && p.contains("undo_id")) UndoToken(p.getLong("undo_token", 0L), p.getLong("undo_id", 0L)) else null
    override fun set(t: UndoToken) { p.edit().putLong("undo_token", t.token).putLong("undo_id", t.recordId).commit() }
    override fun clear() { p.edit().remove("undo_token").remove("undo_id").commit() }
}

/** Su geri alma: widget (bugunun son kaydi) ve bildirim (yalniz o eylemin kaydi). */
object WaterUndo {
    private const val TAG = "WaterUndo"

    /** Bugunun en son su kaydini tek islemde bulur ve siler. Doner: silindi mi (kayit yoksa false). */
    suspend fun undoLastOfDay(ctx: Context, today: LocalDate = LocalDate.now()): Boolean {
        val db = AppDatabase.get(ctx)
        val day = today.toEpochDay()
        val deleted = db.withTransaction {
            val last = WaterUndoLogic.lastOfDay(db.trackingDao().getWaterByDay(day), day)
            last != null && db.trackingDao().deleteWaterById(last.id) > 0
        }
        if (deleted) WidgetUpdater.requestUpdate(ctx)
        return deleted
    }

    /**
     * Bildirim 'Geri al': yalniz [token]'in ekledigi kaydi siler. Doner: silindi mi (belirtec yok/eski,
     * ikinci tiklama ya da kayit zaten silinmisse false). Basarida bildirim 'Geri alindi' olur, widget yenilenir.
     */
    suspend fun undoByToken(ctx: Context, token: Long, today: LocalDate = LocalDate.now(), notify: Boolean = true): Boolean {
        val store = PrefsUndoStore(ctx)
        val id = WaterUndoLogic.claimUndo(store, token) ?: return false
        val deleted = try {
            AppDatabase.get(ctx).trackingDao().deleteWaterById(id) > 0
        } catch (e: Exception) {
            WaterUndoLogic.restoreUndo(store, UndoToken(token, id))
            Log.w(TAG, "geri alma yazilamadi", e)
            return false
        }
        if (!deleted) return false
        val st = WaterState.load(ctx, today)
        if (notify) ReminderNotifier.postWaterUndone(ctx, st.loggedMl, st.goalMl)
        WidgetUpdater.requestUpdate(ctx)
        return true
    }
}

/** Bildirimdeki 'Geri al' dugmesi. */
class WaterUndoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_UNDO) return
        val token = intent.getLongExtra(EXTRA_TOKEN, 0L)
        val app = context.applicationContext
        val pr = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { WaterUndo.undoByToken(app, token) } catch (e: Exception) { Log.w("WaterUndo", "geri alinamadi", e) } finally { pr?.finish() }
        }
    }

    companion object {
        const val ACTION_UNDO = "com.emir.gym.WATER_UNDO"
        const val EXTRA_TOKEN = "token"

        fun pending(ctx: Context, token: Long): PendingIntent {
            val i = Intent(ctx, WaterUndoReceiver::class.java).setAction(ACTION_UNDO).putExtra(EXTRA_TOKEN, token)
            return PendingIntent.getBroadcast(ctx, 6220, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
