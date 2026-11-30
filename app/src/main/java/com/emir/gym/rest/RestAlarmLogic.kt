package com.emir.gym.rest

/** Arka plan alarmi karari (saf mantik; Android'e bagimli degil). */
sealed interface AlarmPlan {
    /** [triggerAtMs] icin alarm kur; [exact] false ise en iyi caba (tam zamanli alarm izni yok). */
    data class Schedule(val triggerAtMs: Long, val exact: Boolean) : AlarmPlan

    /** Calisan sayac yok ya da suresi gecmis: varsa eski alarmi iptal et. */
    data object Cancel : AlarmPlan
}

/** Bildirim izni akisinda sonraki adim. */
enum class NotifStep { NOTHING, ASK, OPEN_SETTINGS }

object RestAlarmLogic {
    /**
     * Sayac durumundan alarm karari. [endAtMs]: calisan sayacin bitis zamani; duraklatilmis ya da
     * iptal edilmis sayac icin null. Bitis gecmisse alarm kurulmaz (uygulama kendisi bitirir).
     */
    fun nextAlarmPlan(endAtMs: Long?, nowMs: Long, canExact: Boolean): AlarmPlan =
        if (endAtMs == null || endAtMs <= nowMs) AlarmPlan.Cancel else AlarmPlan.Schedule(endAtMs, canExact)

    /**
     * Bitisi kim bildirecek? Kayitli bitis zamani bu bitisle ayni ise sayac hala aktiftir ve ilk gelen
     * (alarm ya da uygulama) sahiplenir; iptal/duraklat/ekleme sonrasi eski alarm bos gecer (cift titresim yok).
     */
    fun mayFire(storedEndMs: Long?, endAtMs: Long): Boolean = storedEndMs != null && storedEndMs == endAtMs

    /**
     * Bildirim izni akisi: izin zaten varsa hicbir sey; Android 13+ ta daha once sorulmadiysa sor;
     * aksi halde (sorulmus/reddedilmis ya da eski surum) uygulamanin bildirim ayar sayfasini ac.
     */
    fun notifStep(sdk: Int, enabled: Boolean, asked: Boolean): NotifStep = when {
        enabled -> NotifStep.NOTHING
        sdk >= 33 && !asked -> NotifStep.ASK
        else -> NotifStep.OPEN_SETTINGS
    }

    /** Ilk sayacta otomatik izin istegi: yalnizca sorulacaksa. */
    fun shouldAskOnTimerStart(sdk: Int, enabled: Boolean, asked: Boolean): Boolean =
        notifStep(sdk, enabled, asked) == NotifStep.ASK
}
