package com.emir.gym.workout

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** Oturum durumunun SharedPreferences'ta saklanmasi (sema degismez). Yazimlar commit ile kalicidir. */
class WorkoutSession(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    init { if (activeFlow.value == null) activeFlow.value = p.getBoolean(K_ACTIVE, false) }

    fun load(): SessionState = SessionState(
        active = p.getBoolean(K_ACTIVE, false),
        epochDay = p.getLong(K_DAY, 0L),
        weekday = p.getInt(K_WEEKDAY, 0),
        seq = p.getLong(K_SEQ, 0L),
        startedAtMs = p.getLong(K_STARTED, 0L),
        lastEventMs = p.getLong(K_LAST_EVENT, 0L),
        skipped = p.getStringSet(K_SKIPPED, emptySet())?.toSet() ?: emptySet(),
    )

    fun save(s: SessionState) {
        p.edit()
            .putBoolean(K_ACTIVE, s.active).putLong(K_DAY, s.epochDay).putInt(K_WEEKDAY, s.weekday)
            .putLong(K_SEQ, s.seq).putLong(K_STARTED, s.startedAtMs).putLong(K_LAST_EVENT, s.lastEventMs)
            .putStringSet(K_SKIPPED, s.skipped)
            .commit()
        activeFlow.value = s.active
    }

    /** Yeni oturum; seq onceki oturumun eski bildirim eylemleri eslesmesin diye kaldigi yerden devam eder. */
    fun start(epochDay: Long, weekday: Int, nowMs: Long): SessionState {
        val s = SessionState(true, epochDay, weekday, load().seq + 1, nowMs, nowMs, emptySet())
        save(s)
        p.edit().remove(K_LAST_KEY).remove(K_NOTE).remove(K_NOTE_KEY).commit()
        return s
    }

    fun end() {
        save(load().copy(active = false, skipped = emptySet()))
        p.edit().remove(K_LAST_KEY).remove(K_NOTE).remove(K_NOTE_KEY).commit()
    }

    var lastKey: String?
        get() = p.getString(K_LAST_KEY, null)
        set(v) { p.edit().putString(K_LAST_KEY, v).commit() }

    /** Kisa not (rekor / kayit hatasi); yalnizca [noteKey] icerigi surerken gosterilir. */
    fun setNote(text: String?, key: String?) {
        p.edit().apply { if (text == null) { remove(K_NOTE); remove(K_NOTE_KEY) } else { putString(K_NOTE, text); putString(K_NOTE_KEY, key) } }.commit()
    }

    fun noteFor(key: String): String? = if (p.getString(K_NOTE_KEY, null) == key) p.getString(K_NOTE, null) else null

    /** Kilit ekraninda hareket adi ve kontroller gorunsun mu (varsayilan acik). */
    var showOnLock: Boolean
        get() = p.getBoolean(K_SHOW_LOCK, true)
        set(v) { p.edit().putBoolean(K_SHOW_LOCK, v).commit() }

    companion object {
        const val PREFS = "workout_session"
        private const val K_ACTIVE = "active"
        private const val K_DAY = "epoch_day"
        private const val K_WEEKDAY = "weekday"
        private const val K_SEQ = "seq"
        private const val K_STARTED = "started_at"
        private const val K_LAST_EVENT = "last_event"
        private const val K_SKIPPED = "skipped"
        private const val K_LAST_KEY = "last_key"
        private const val K_NOTE = "note"
        private const val K_NOTE_KEY = "note_key"
        private const val K_SHOW_LOCK = "show_on_lock"

        /** Arayuzun gozlemi icin: oturum acik mi (null = henuz okunmadi). */
        val activeFlow = MutableStateFlow<Boolean?>(null)
    }
}
