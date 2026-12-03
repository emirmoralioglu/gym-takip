package com.emir.gym.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExerciseImagesTest {
    private val assetsDir = File("src/main/assets/${ExerciseImages.ASSET_DIR}")

    @Test fun knownExercise() = assertEquals("bench_press.webp", ExerciseImages.fileFor("Bench press"))

    @Test fun unknownExerciseIsNull() {
        assertNull(ExerciseImages.fileFor("Benim ozel hareketim"))
        assertNull(ExerciseImages.assetPath("Benim ozel hareketim"))
        assertNull(ExerciseImages.fileFor(""))
    }

    @Test fun caseSpaceAndTurkishDotNormalization() {
        assertEquals("bench_press.webp", ExerciseImages.fileFor("  BENCH PRESS "))
        assertEquals("bench_press.webp", ExerciseImages.fileFor("bench press"))
        // Turkce buyuk I / noktali I / dotless i ayni harf sayilir
        assertEquals("lat_pulldown.webp", ExerciseImages.fileFor("LAT PULLDOWN"))
        assertEquals("lat_pulldown.webp", ExerciseImages.fileFor("Lat Pulldown".replace('i', 'ı')))
        assertEquals("pull_up.webp", ExerciseImages.fileFor("PULL-UP"))
    }

    @Test fun everyCatalogExerciseHasMappingAndFileExists() {
        val missingMap = ExerciseCatalog.all.filter { ExerciseImages.fileFor(it.name) == null }.map { it.name }
        assertTrue("Eslesmeyen katalog hareketleri: $missingMap", missingMap.isEmpty())
        assertTrue("assets klasoru yok: ${assetsDir.absolutePath}", assetsDir.isDirectory)
        val missingFile = ExerciseImages.allFiles.filterNot { File(assetsDir, it).isFile && File(assetsDir, it).length() > 0 }
        assertTrue("Dosyasi olmayan eslesmeler: $missingFile", missingFile.isEmpty())
    }

    @Test fun noOrphanFilesAndSizeBudget() {
        val onDisk = assetsDir.listFiles()!!.map { it.name }.toSet()
        assertEquals(ExerciseImages.allFiles.toSet(), onDisk)
        assertTrue(assetsDir.listFiles()!!.sumOf { it.length() } < 15L * 1024 * 1024)
        assertNotNull(ExerciseImages.assetPath("Plank"))
    }
}
