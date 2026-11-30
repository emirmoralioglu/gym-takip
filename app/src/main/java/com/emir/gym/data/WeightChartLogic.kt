package com.emir.gym.data

enum class WeightRange(val days: Int?) { W4(28), W12(84), ALL(null) }

/** Kilo grafigi icin saf yardimcilar: aralik suzme ve 7 gunluk hareketli ortalama. */
object WeightChartLogic {
    const val AVG_WINDOW_DAYS = 7

    /** Tarihe gore artan, gecerli (kg>0) tartilar. */
    fun clean(series: List<BodyWeight>): List<BodyWeight> =
        series.filter { it.kg > 0.0 && it.kg.isFinite() }.sortedBy { it.epochDay }

    /**
     * [today] dahil son N gun (28 / 84) ya da tumu. Alt sinir: epochDay > today - N.
     */
    fun inRange(series: List<BodyWeight>, range: WeightRange, today: Long): List<BodyWeight> {
        val d = range.days ?: return clean(series)
        return clean(series).filter { it.epochDay > today - d && it.epochDay <= today }
    }

    /**
     * Her tarti icin o gunun ve onceki 6 gunun (7 gunluk pencere) tartilarinin ortalamasi. [sorted] artan sirali.
     * Disaridan filtrelenmis liste verilirse pencere yalniz o listeyi gorur; tam seriyle hesaplayip dilimlemek daha dogrudur.
     */
    fun movingAverage(sorted: List<BodyWeight>): List<Double> = sorted.map { w ->
        val win = sorted.filter { it.epochDay in (w.epochDay - AVG_WINDOW_DAYS + 1)..w.epochDay }
        win.sumOf { it.kg } / win.size
    }
}
