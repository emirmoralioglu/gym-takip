package com.emir.gym.photos

import com.emir.gym.assistant.TextClean
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyPhoto
import com.emir.gym.data.BodyWeight
import java.util.Locale

/** Ay basligi altindaki fotograflar (en yeni ay en uste). */
data class PhotoMonth(val year: Int, val month: Int, val photos: List<BodyPhoto>) {
    val title: String get() = BodyPhotoLogic.MONTHS[month - 1] + " " + year
}

/** Sahipsiz dosya taramasi icin dosya adi ve son degisme zamani (ms). */
data class PhotoFileInfo(val name: String, val lastModified: Long)

/** Vucut fotografi icin saf (Android'siz) kurallar. */
object BodyPhotoLogic {
    val ANGLES = listOf("FRONT", "SIDE", "BACK", "OTHER")
    const val MAX_NOTE = 120
    /** Yeni yazilan dosyalara dokunma suresi (ekleme sirasinda dosya var, DB satiri henuz yok). */
    const val ORPHAN_MIN_AGE_MS = 60_000L
    val MONTHS = listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")

    fun validAngle(a: String): Boolean = a in ANGLES

    /** Bugunden sonraki tarih kabul edilmez. */
    fun isFuture(epochDay: Long, today: Long): Boolean = epochDay > today

    /** Temizlenmis not; en fazla [MAX_NOTE] karakter degilse null (reddedilir). */
    fun cleanNote(raw: String): String? = TextClean.clean(raw).takeIf { it.length <= MAX_NOTE }

    /** Aci filtresi; [angle] null = hepsi. Sira korunur. */
    fun filter(photos: List<BodyPhoto>, angle: String?): List<BodyPhoto> =
        if (angle == null) photos else photos.filter { it.angle == angle }

    /** Aya gore gruplar: aylar ve ay icindeki fotograflar tarih azalan (esitse id azalan). */
    fun groupByMonth(photos: List<BodyPhoto>): List<PhotoMonth> {
        val sorted = photos.sortedWith(compareByDescending<BodyPhoto> { it.epochDay }.thenByDescending { it.id })
        val out = ArrayList<PhotoMonth>()
        for (p in sorted) {
            val d = java.time.LocalDate.ofEpochDay(p.epochDay)
            val last = out.lastOrNull()
            if (last != null && last.year == d.year && last.month == d.monthValue) {
                out[out.size - 1] = last.copy(photos = last.photos + p)
            } else {
                out += PhotoMonth(d.year, d.monthValue, listOf(p))
            }
        }
        return out
    }

    /** Verilen gunde ya da ondeki en yakin tarti (sonraki gunler sayilmaz); yoksa null. */
    fun nearestWeight(weights: List<BodyWeight>, day: Long): BodyWeight? =
        weights.filter { it.epochDay <= day }.maxByOrNull { it.epochDay }

    /** Verilen gunde ya da ondeki en yakin bel olcusu (cm); bel bos olan kayitlar atlanir. */
    fun nearestWaist(measurements: List<BodyMeasurement>, day: Long): Double? =
        measurements.filter { it.epochDay <= day && it.waistCm != null }.maxByOrNull { it.epochDay }?.waistCm

    /** '82,4 kg · bel 85,5 cm'; ikisi de yoksa null (uydurma deger yok). */
    fun measureLine(weightKg: Double?, waistCm: Double?): String? {
        val parts = listOfNotNull(weightKg?.let { num(it) + " kg" }, waistCm?.let { "bel " + num(it) + " cm" })
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** 'iki fotoğraf arası 42 gün · −1,8 kg · bel −2,5 cm'; veri olmayan parca atlanir. Eski -> yeni yonunde fark. */
    fun diffText(a: BodyPhoto, b: BodyPhoto, weights: List<BodyWeight>, measurements: List<BodyMeasurement>): String {
        val (older, newer) = if (a.epochDay <= b.epochDay) a to b else b to a
        val days = newer.epochDay - older.epochDay
        val parts = ArrayList<String>()
        parts += if (days == 0L) "iki fotoğraf arası aynı gün" else "iki fotoğraf arası $days gün"
        val w0 = nearestWeight(weights, older.epochDay)?.kg
        val w1 = nearestWeight(weights, newer.epochDay)?.kg
        if (w0 != null && w1 != null) parts += signed(w1 - w0) + " kg"
        val c0 = nearestWaist(measurements, older.epochDay)
        val c1 = nearestWaist(measurements, newer.epochDay)
        if (c0 != null && c1 != null) parts += "bel " + signed(c1 - c0) + " cm"
        return parts.joinToString(" · ")
    }

    /** Iki fotograf ayni aciya ait degilse uyari gerekir. */
    fun anglesDiffer(a: BodyPhoto, b: BodyPhoto): Boolean = a.angle != b.angle

    /**
     * Sahipsiz dosya karari: DB'de referansi olmayan VE yasi en az [minAgeMs] olan dosyalar.
     * Yeni yazilmis dosya (ekleme sirasinda) korunur.
     */
    fun orphans(files: List<PhotoFileInfo>, referenced: Set<String>, nowMs: Long, minAgeMs: Long = ORPHAN_MIN_AGE_MS): List<String> =
        files.filter { it.name !in referenced && nowMs - it.lastModified >= minAgeMs }.map { it.name }

    private fun num(v: Double): String = String.format(Locale.US, "%.1f", v).replace('.', ',')

    /** Isaretli fark: -1,8 -> '−1,8' (gercek eksi isareti), +0,5 -> '+0,5', yuvarlaninca 0 -> '0,0'. */
    private fun signed(v: Double): String {
        val r = Math.round(v * 10.0) / 10.0
        val s = num(Math.abs(r))
        return when {
            r > 0 -> "+$s"
            r < 0 -> "−$s"
            else -> s
        }
    }
}
