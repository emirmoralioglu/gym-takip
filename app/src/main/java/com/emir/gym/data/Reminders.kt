package com.emir.gym.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Hatirlatma ayarlari. Dakikalar gun basindan itibaren (0..1439). Hepsi varsayilan KAPALI. */
data class ReminderSettings(
    val waterEnabled: Boolean = false,
    val waterStartMin: Int = 10 * 60,
    val waterEndMin: Int = 21 * 60,
    val waterIntervalMin: Int = 60,
    val waterAmountMl: Int = 250,
    val creatine: Boolean = false,
    /** Acik: miktar her hatirlatmada hedefe gore hesaplanir; kapali: sabit [waterAmountMl]. */
    val waterAuto: Boolean = true,
    val weeklyEnabled: Boolean = false,
    /** 1 = Pazartesi ... 7 = Pazar. */
    val weeklyDay: Int = 7,
    val weeklyMin: Int = 20 * 60,
    val sleepEnabled: Boolean = false,
    val sleepMin: Int = 23 * 60,
    /** Sabah brifingi (kural tabanli); varsayilan kapali, 08:30. */
    val briefEnabled: Boolean = false,
    val briefMin: Int = 8 * 60 + 30,
)

/** Dogrulama (saf, testli). Hata yoksa null, varsa Turkce mesaj. */
object ReminderRules {
    const val INTERVAL_MIN = 30
    const val INTERVAL_MAX = 360
    const val AMOUNT_MIN = 100
    const val AMOUNT_MAX = 1000

    private fun minuteOk(m: Int) = m in 0..(24 * 60 - 1)

    fun validate(s: ReminderSettings): String? = when {
        !minuteOk(s.waterStartMin) || !minuteOk(s.waterEndMin) -> "Geçersiz saat"
        s.waterEndMin <= s.waterStartMin -> "Bitiş saati başlangıçtan sonra olmalı"
        s.waterIntervalMin !in INTERVAL_MIN..INTERVAL_MAX -> "Aralık $INTERVAL_MIN–$INTERVAL_MAX dakika olmalı"
        s.waterAmountMl !in AMOUNT_MIN..AMOUNT_MAX -> "Miktar $AMOUNT_MIN–$AMOUNT_MAX ml olmalı"
        s.weeklyDay !in 1..7 || !minuteOk(s.weeklyMin) -> "Geçersiz haftalık özet zamanı"
        !minuteOk(s.sleepMin) -> "Geçersiz yatma saati"
        !minuteOk(s.briefMin) -> "Geçersiz brifing saati"
        else -> null
    }
}

/** Gunluk su hedefi (toplamsal): temel + kreatin + sauna + yuzme, ust sinirli. */
object WaterTarget {
    const val CREATINE_ML = 500
    const val SAUNA_ML = 500
    const val SWIM_ML = 500
    /** Ek miktarlarin ulasabilecegi toplam ust sinir; temel hedef bunu asarsa ek verilmez. */
    const val MAX_TOTAL_ML = 6000

    data class Goal(val baseMl: Int, val creatineMl: Int, val saunaMl: Int, val swimMl: Int) {
        val bonusMl: Int get() = creatineMl + saunaMl + swimMl
        val totalMl: Int get() = baseMl + bonusMl
    }

    fun goal(baseMl: Int, creatine: Boolean, sauna: Boolean, swim: Boolean): Goal {
        var room = maxOf(0, MAX_TOTAL_ML - baseMl)
        fun take(on: Boolean, ml: Int): Int {
            if (!on) return 0
            val g = minOf(ml, room)
            room -= g
            return g
        }
        val c = take(creatine, CREATINE_ML)
        val s = take(sauna, SAUNA_ML)
        val w = take(swim, SWIM_ML)
        return Goal(baseMl, c, s, w)
    }

    /** O gunun kayitlarindan hedef (sauna/yuzme o gun kaydi varsa; buhar saymaz). */
    fun forDay(baseMl: Int, creatine: Boolean, epochDay: Long, activities: List<ActivityLog>): Goal =
        goal(
            baseMl, creatine,
            sauna = activities.any { it.epochDay == epochDay && it.type == ActivityType.SAUNA },
            swim = activities.any { it.epochDay == epochDay && it.type == ActivityType.YUZME },
        )

    /** 'temel 2500 + kreatin 500 + sauna 500'. */
    fun breakdown(g: Goal): String = buildList {
        add("temel ${g.baseMl}")
        if (g.creatineMl > 0) add("kreatin ${g.creatineMl}")
        if (g.saunaMl > 0) add("sauna ${g.saunaMl}")
        if (g.swimMl > 0) add("yüzme ${g.swimMl}")
    }.joinToString(" + ")

    /** 'Bugünün hedefi: 3500 ml (temel 2500 + kreatin 500 + sauna 500)'. */
    fun describe(g: Goal): String = "Bugünün hedefi: ${g.totalMl} ml (${breakdown(g)})"
}

enum class WaterDecision { SHOW, SKIP_OUTSIDE, SKIP_DONE, SKIP_AHEAD }

/** Hatirlatma zamanlama ve akilli atlama (saf). */
object ReminderLogic {
    /** Pencere ici slotlar: start, start+aralik, ... <= end. */
    fun waterSlots(s: ReminderSettings): List<Int> {
        val out = ArrayList<Int>()
        var m = s.waterStartMin
        while (m <= s.waterEndMin) { out += m; m += s.waterIntervalMin }
        return out
    }

    /** [now]'dan KESINLIKLE sonraki su hatirlatmasi; pencere disi/bitmisse ertesi gun baslangici. */
    fun nextReminder(now: LocalDateTime, s: ReminderSettings): LocalDateTime {
        val slots = waterSlots(s)
        val nowMin = now.hour * 60 + now.minute
        val today = slots.firstOrNull { it > nowMin }
        val base = now.toLocalDate()
        return if (today != null) at(base, today) else at(base.plusDays(1), slots.first())
    }

    /** Her gun ayni saatte tekrar eden hatirlatma (uyku): sonraki an (kesin sonra). */
    fun nextDaily(now: LocalDateTime, minuteOfDay: Int): LocalDateTime {
        val nowMin = now.hour * 60 + now.minute
        val base = now.toLocalDate()
        return if (minuteOfDay > nowMin) at(base, minuteOfDay) else at(base.plusDays(1), minuteOfDay)
    }

    /** Haftalik hatirlatma: [day] (1..7) gunu [minuteOfDay]'da; kesin sonraki. */
    fun nextWeekly(now: LocalDateTime, day: Int, minuteOfDay: Int): LocalDateTime {
        val nowMin = now.hour * 60 + now.minute
        val ahead = ((day - now.dayOfWeek.value) + 7) % 7
        var date = now.toLocalDate().plusDays(ahead.toLong())
        if (ahead == 0 && minuteOfDay <= nowMin) date = date.plusDays(7)
        return at(date, minuteOfDay)
    }

    private fun at(d: LocalDate, minute: Int): LocalDateTime = LocalDateTime.of(d, LocalTime.of(minute / 60, minute % 60))

    /** Pencere icinde dogrusal beklenen ilerleme (0..1): baslangicta 0, bitiste 1. */
    fun expectedFraction(nowMin: Int, startMin: Int, endMin: Int): Double {
        if (endMin <= startMin) return 1.0
        return ((nowMin - startMin).toDouble() / (endMin - startMin)).coerceIn(0.0, 1.0)
    }

    /** Toplam hedefin %10'u yemek ve iceceklerden sayilir: icilecek su = hedef x 0.90 - kayitli. */
    const val DRINK_SHARE = 0.90
    const val AUTO_MIN_ML = 100
    const val AUTO_MAX_ML = 1000
    const val AUTO_STEP_ML = 50

    /** Penceredeki hatirlatma sayisi, bu hatirlatma (en yakin gecmis slot) dahil. */
    fun remainingSlots(nowMin: Int, s: ReminderSettings): Int {
        val slots = waterSlots(s)
        val current = slots.lastOrNull { it <= nowMin } ?: slots.first()
        return slots.count { it >= current }
    }

    /**
     * Otomatik miktar: kalanIhtiyac / kalan hatirlatma, 50 ml'ye yuvarlanir, 100..1000 arasi sinirlanir.
     * Kalan ihtiyac 0 ise null (bildirim gosterilmez).
     */
    fun suggestedAmount(nowMin: Int, s: ReminderSettings, loggedMl: Int, goalMl: Int): Int? {
        val need = goalMl * DRINK_SHARE - loggedMl
        if (need <= 0.0) return null
        val raw = need / remainingSlots(nowMin, s)
        val rounded = (Math.round(raw / AUTO_STEP_ML) * AUTO_STEP_ML).toInt()
        return rounded.coerceIn(AUTO_MIN_ML, AUTO_MAX_ML)
    }

    /**
     * Su hatirlatmasi gosterilsin mi. Pencere disinda (gec teslim) gosterilmez; hedef dolduysa ya da kayitli su
     * beklenenden fazlaysa gosterilmez.
     */
    fun waterDecision(nowMin: Int, s: ReminderSettings, loggedMl: Int, goalMl: Int): WaterDecision {
        if (nowMin < s.waterStartMin || nowMin > s.waterEndMin) return WaterDecision.SKIP_OUTSIDE
        if (goalMl > 0 && loggedMl >= goalMl) return WaterDecision.SKIP_DONE
        val expected = goalMl * expectedFraction(nowMin, s.waterStartMin, s.waterEndMin)
        return if (loggedMl > expected) WaterDecision.SKIP_AHEAD else WaterDecision.SHOW
    }
}

/** Bildirim eylemi tekrari: ayni bildirimin eylemi iki kez islenmez. */
interface TokenStore {
    fun last(): Long?
    fun put(token: Long)
    fun clear()
}

object ActionDedup {
    private val lock = Any()

    /** Yeni belirteci sahiplenir (true); ayni belirtec daha once islendiyse false. */
    fun claim(store: TokenStore, token: Long): Boolean = synchronized(lock) {
        if (store.last() == token) false else { store.put(token); true }
    }

    /** Islem basarisiz olduysa belirteci birakir (kullanici yeniden deneyebilsin). */
    fun release(store: TokenStore, token: Long) = synchronized(lock) {
        if (store.last() == token) store.clear()
    }
}

enum class ReminderKind { WATER, WEEKLY, SLEEP, MORNING_BRIEF }

object ReminderPlan {
    /** [kind] icin sonraki zaman; hatirlatma kapaliysa null (alarm iptal edilir). */
    fun next(kind: ReminderKind, s: ReminderSettings, now: LocalDateTime): LocalDateTime? = when (kind) {
        ReminderKind.WATER -> if (s.waterEnabled) ReminderLogic.nextReminder(now, s) else null
        ReminderKind.WEEKLY -> if (s.weeklyEnabled) ReminderLogic.nextWeekly(now, s.weeklyDay, s.weeklyMin) else null
        ReminderKind.SLEEP -> if (s.sleepEnabled) ReminderLogic.nextDaily(now, s.sleepMin) else null
        ReminderKind.MORNING_BRIEF -> if (s.briefEnabled) ReminderLogic.nextDaily(now, s.briefMin) else null
    }
}
