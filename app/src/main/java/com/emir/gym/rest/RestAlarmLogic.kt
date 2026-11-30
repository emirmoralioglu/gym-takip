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

    private val lock = Any()

    /** Bitisi sahiplenir: kayitli bitis aynıysa kaydi siler ve true doner (alarm ile uygulama arasinda tek taraf). */
    fun claim(store: EndStore, endAtMs: Long): Boolean = synchronized(lock) {
        if (!mayFire(store.get(), endAtMs)) false else { store.clear(); true }
    }

    /**
     * Bitis bildirimi: uygulama ekrandaysa yalnizca titresim; degilse bildirim gosterilir (kanal titresimi
     * sistemce calar), gosterilemezse (izin yok/engelli) USAGE_ALARM yedek titresimi. Her durumda tek titresim.
     */
    fun deliver(foreground: Boolean, post: () -> Boolean, vibrate: () -> Unit, vibrateAlarm: () -> Unit) {
        if (foreground) { vibrate(); return }
        if (!post()) vibrateAlarm()
    }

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
