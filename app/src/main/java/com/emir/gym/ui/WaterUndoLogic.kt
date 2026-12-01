package com.emir.gym.ui

import com.emir.gym.data.WaterLog

/** "Sifirla" onayinda gosterilen sayi ve toplam ml. */
data class WaterSummary(val count: Int, val ml: Int) {
    val isEmpty: Boolean get() = count == 0
}

sealed interface WaterResetDecision {
    data object Proceed : WaterResetDecision
    data class Mismatch(val actual: WaterSummary) : WaterResetDecision
}

/** Bildirim 'Geri al' belirteci: hangi bildirim eyleminin hangi kaydi ekledigi. */
data class UndoToken(val token: Long, val recordId: Long)

interface UndoStore {
    fun get(): UndoToken?
    fun set(t: UndoToken)
    fun clear()
}

/** Su geri alma / sifirlama kurallari. Android'siz, saf. */
object WaterUndoLogic {
    /** Yalniz [epochDay] gununun kayitlari icinde en buyuk id'li (son) kayit; yoksa null. */
    fun lastOfDay(logs: List<WaterLog>, epochDay: Long): WaterLog? =
        logs.filter { it.epochDay == epochDay }.maxByOrNull { it.id }

    fun summary(logs: List<WaterLog>, epochDay: Long): WaterSummary {
        val day = logs.filter { it.epochDay == epochDay }
        return WaterSummary(day.size, day.sumOf { it.ml })
    }

    /** Silme aninda: onaydaki sayi/ml gercek durumla birebir degilse silinmez. */
    fun decideReset(expected: WaterSummary, actual: WaterSummary): WaterResetDecision =
        if (expected == actual) WaterResetDecision.Proceed else WaterResetDecision.Mismatch(actual)

    /**
     * Bildirimden geri alma: yalniz o eylemin belirteci saklisiysa kayit id'sini verir ve belirteci
     * tek adimda temizler (ikinci tiklama null doner). Gecersiz belirtec (0) hicbir sey yapmaz.
     */
    fun claimUndo(store: UndoStore, token: Long): Long? = synchronized(store) {
        val cur = store.get()
        if (token == 0L || cur == null || cur.token != token) null
        else { store.clear(); cur.recordId }
    }

    /** Silme basarisiz olduysa belirteci geri koyar (yeniden denenebilsin). */
    fun restoreUndo(store: UndoStore, t: UndoToken) = synchronized(store) { if (store.get() == null) store.set(t) }
}
