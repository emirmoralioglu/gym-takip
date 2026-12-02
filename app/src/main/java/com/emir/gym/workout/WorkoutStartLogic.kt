package com.emir.gym.workout

/** Widget'tan antrenman baslatma karari (saf, Android'siz). */
object WorkoutStartLogic {
    enum class Decision {
        /** Oturum ac ve bildirimi goster. */
        START,
        /** Zaten aktif oturum var: ikinci oturum/bildirim acilmaz. */
        ALREADY_ACTIVE,
        /** Bugun agirlik gunu degil ya da hareket yok. */
        NOT_STARTABLE,
        /** Bildirim izni yok: baslatma yerine uygulama acilir (izin akisi). */
        OPEN_APP,
    }

    fun decide(state: SessionState, nowMs: Long, today: Long, startable: Boolean, canNotify: Boolean): Decision = when {
        state.active && !WorkoutModeCore.shouldAutoEnd(state, nowMs, today) -> Decision.ALREADY_ACTIVE
        !startable -> Decision.NOT_STARTABLE
        !canNotify -> Decision.OPEN_APP
        else -> Decision.START
    }
}
