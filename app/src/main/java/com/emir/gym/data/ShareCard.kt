package com.emir.gym.data

import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Paylasilabilir haftalik ozet kartinin veri modeli. Yalniz [WeeklyReport]'ta zaten hesaplanmis degerleri tasir;
 * isim yok. Kilo, includeBody acik degilse modele HIC girmez (null).
 */
data class ShareCardModel(
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    val hasData: Boolean,
    val doneDays: Int,
    val plannedDays: Int,
    val totalSets: Int,
    val tonnageKg: Int,
    val recordCount: Int,
    val waterAvgMl: Int?,
    val caloriesAvg: Int?,
    val proteinAvgG: Int?,
    val weightFirstKg: Double?,
    val weightLastKg: Double?,
    val weightChangeKg: Double?,
) {
    val showsBody: Boolean get() = weightFirstKg != null || weightLastKg != null
}

object ShareCardLogic {
    const val WIDTH_PX = 1080
    const val HEIGHT_PX = 1350
    const val DIR = "sharecard"
    private const val PREFIX = "spor-gunlugu-"
    private const val EXT = ".png"

    fun build(r: WeeklyReport, includeBody: Boolean): ShareCardModel = ShareCardModel(
        weekStart = r.weekStart,
        weekEnd = r.weekStart.plusDays(6),
        hasData = r.hasData,
        doneDays = r.doneDays,
        plannedDays = r.plannedDays,
        totalSets = r.totalSets,
        tonnageKg = r.tonnageKg.roundToInt(),
        recordCount = r.recordExercises.size,
        waterAvgMl = r.waterAvgMl,
        caloriesAvg = r.caloriesAvg,
        proteinAvgG = r.proteinAvgG?.roundToInt(),
        weightFirstKg = if (includeBody) r.weightFirstKg else null,
        weightLastKg = if (includeBody) r.weightLastKg else null,
        weightChangeKg = if (includeBody) r.weightChangeKg else null,
    )

    fun fileName(weekStart: LocalDate): String = "$PREFIX$weekStart$EXT"

    fun isShareCardFile(name: String): Boolean = name.startsWith(PREFIX) && name.endsWith(EXT)

    /** Yeni kart yazilmadan once silinecek eski paylasim PNG'leri (yalniz bu ozelligin kart dosyalari). */
    fun staleFiles(existing: List<String>): List<String> = existing.filter { isShareCardFile(it) }
}
