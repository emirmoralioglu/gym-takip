package com.emir.gym.photos

import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyPhoto
import com.emir.gym.data.BodyWeight
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyPhotoLogicTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun photo(id: Long, epochDay: Long, angle: String = "FRONT") =
        BodyPhoto(id, epochDay, angle, "$id.jpg", "${id}_t.jpg", "", 0)

    // ---- ay gruplama ----
    @Test fun groupsByMonthNewestFirst() {
        val list = listOf(
            photo(1, day(2026, 10, 5)), photo(2, day(2026, 12, 1)), photo(3, day(2026, 12, 20)),
            photo(4, day(2025, 12, 31)), photo(5, day(2026, 10, 5)),
        )
        val g = BodyPhotoLogic.groupByMonth(list)
        assertEquals(listOf("Aralık 2026", "Ekim 2026", "Aralık 2025"), g.map { it.title })
        assertEquals(listOf(3L, 2L), g[0].photos.map { it.id })
        assertEquals(listOf(5L, 1L), g[1].photos.map { it.id }) // ayni gun: id azalan
    }

    @Test fun emptyGroup() = assertTrue(BodyPhotoLogic.groupByMonth(emptyList()).isEmpty())

    // ---- aci filtresi ----
    @Test fun filterByAngle() {
        val list = listOf(photo(1, 10, "FRONT"), photo(2, 11, "SIDE"), photo(3, 12, "FRONT"))
        assertEquals(listOf(1L, 3L), BodyPhotoLogic.filter(list, "FRONT").map { it.id })
        assertEquals(3, BodyPhotoLogic.filter(list, null).size)
        assertTrue(BodyPhotoLogic.filter(list, "BACK").isEmpty())
    }

    // ---- en yakin kayit ----
    @Test fun nearestWeightSameDayOrPrevious() {
        val w = listOf(BodyWeight(100, 82.0), BodyWeight(110, 80.0), BodyWeight(120, 79.0))
        assertEquals(80.0, BodyPhotoLogic.nearestWeight(w, 110)!!.kg, 0.0) // ayni gun
        assertEquals(80.0, BodyPhotoLogic.nearestWeight(w, 118)!!.kg, 0.0) // onceki en yakin (sonraki 120 degil)
        assertEquals(82.0, BodyPhotoLogic.nearestWeight(w, 109)!!.kg, 0.0)
        assertNull(BodyPhotoLogic.nearestWeight(w, 99)) // oncesinde kayit yok
        assertNull(BodyPhotoLogic.nearestWeight(emptyList(), 99))
    }

    @Test fun nearestWaistSkipsMissingWaist() {
        val m = listOf(BodyMeasurement(100, 90.0, 38.0), BodyMeasurement(110, null, 38.0, 100.0))
        assertEquals(90.0, BodyPhotoLogic.nearestWaist(m, 115)!!, 0.0)
        assertNull(BodyPhotoLogic.nearestWaist(m, 99))
    }

    @Test fun measureLine() {
        assertEquals("82.4 kg · bel 85.5 cm", BodyPhotoLogic.measureLine(82.4, 85.5))
        assertEquals("82.4 kg", BodyPhotoLogic.measureLine(82.4, null))
        assertEquals("bel 85.5 cm", BodyPhotoLogic.measureLine(null, 85.5))
        assertNull(BodyPhotoLogic.measureLine(null, null))
    }

    // ---- karsilastirma farki ----
    @Test fun diffText() {
        val a = photo(1, 1000)
        val b = photo(2, 1042)
        val w = listOf(BodyWeight(990, 82.4), BodyWeight(1040, 80.6))
        val m = listOf(BodyMeasurement(990, 85.5, 38.0), BodyMeasurement(1040, 83.0, 38.0))
        assertEquals("iki fotoğraf arası 42 gün · −1.8 kg · bel −2.5 cm", BodyPhotoLogic.diffText(a, b, w, m))
        // secim sirasi sonucu degistirmez
        assertEquals("iki fotoğraf arası 42 gün · −1.8 kg · bel −2.5 cm", BodyPhotoLogic.diffText(b, a, w, m))
    }

    @Test fun diffTextPositiveAndMissingParts() {
        val a = photo(1, 1000)
        val b = photo(2, 1001)
        val w = listOf(BodyWeight(1000, 80.0), BodyWeight(1001, 80.5))
        assertEquals("iki fotoğraf arası 1 gün · +0.5 kg", BodyPhotoLogic.diffText(a, b, w, emptyList()))
        assertEquals("iki fotoğraf arası aynı gün", BodyPhotoLogic.diffText(a, a, emptyList(), emptyList()))
        // yalniz bir ucta veri varsa fark uydurulmaz
        assertEquals("iki fotoğraf arası 1 gün", BodyPhotoLogic.diffText(a, b, listOf(BodyWeight(1001, 80.5)), emptyList()))
    }

    @Test fun anglesDiffer() {
        assertTrue(BodyPhotoLogic.anglesDiffer(photo(1, 1, "FRONT"), photo(2, 1, "SIDE")))
        assertFalse(BodyPhotoLogic.anglesDiffer(photo(1, 1, "FRONT"), photo(2, 2, "FRONT")))
    }

    // ---- not ----
    @Test fun noteCleanAndLimit() {
        assertEquals("sabah çekimi", BodyPhotoLogic.cleanNote("  sabah‮\n çekimi "))
        assertEquals("", BodyPhotoLogic.cleanNote("​‏"))
        assertEquals(120, BodyPhotoLogic.cleanNote("a".repeat(120))!!.length)
        assertNull(BodyPhotoLogic.cleanNote("a".repeat(121)))
    }

    @Test fun angleValidation() {
        assertTrue(BodyPhotoLogic.validAngle("OTHER"))
        assertFalse(BodyPhotoLogic.validAngle("TOP"))
    }

    // ---- gelecek tarih ----
    @Test fun futureDayRejected() {
        assertTrue(BodyPhotoLogic.isFuture(101, 100))
        assertFalse(BodyPhotoLogic.isFuture(100, 100))
        assertFalse(BodyPhotoLogic.isFuture(1, 100))
    }

    // ---- sahipsiz dosya karari ----
    @Test fun orphansRespectAgeThreshold() {
        val now = 1_000_000L
        val files = listOf(
            PhotoFileInfo("kept.jpg", now - 600_000),            // referansli
            PhotoFileInfo("old_orphan.jpg", now - 61_000),       // eski, sahipsiz -> silinir
            PhotoFileInfo("edge.jpg", now - 60_000),             // tam esik -> silinir
            PhotoFileInfo("fresh.jpg", now - 59_999),            // yeni yazildi -> dokunma
        )
        assertEquals(listOf("old_orphan.jpg", "edge.jpg"), BodyPhotoLogic.orphans(files, setOf("kept.jpg"), now))
    }
}
