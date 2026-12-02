package com.emir.gym.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Log
import android.util.LruCache
import com.emir.gym.assistant.ImageException
import com.emir.gym.assistant.ImageMath
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Yazilmis dosya adlari (yalniz ad; klasor sabit). */
data class StoredPhoto(val fileName: String, val thumbName: String)

/**
 * filesDir/body_photos: tam gorsel (<uuid>.jpg, uzun kenar <= 1600, JPEG ~85) ve kucuk resim (<uuid>_t.jpg, ~400 px).
 * Gorsel yeniden kodlanir: EXIF (konum dahil) tasinmaz, yon piksellere uygulanir.
 */
class BodyPhotoStore(context: Context) {
    val dir: File = File(context.applicationContext.filesDir, DIR_NAME)

    /**
     * Gorseli hazirlayip iki dosyayi yazar. Hata olursa yazilanlari siler ve [ImageException] firlatir.
     * @param open her cagrida yeni InputStream acar (birden fazla kez okunur).
     */
    fun prepareAndWrite(open: () -> InputStream?): StoredPhoto {
        val written = ArrayList<File>()
        try {
            return write(open, written)
        } catch (e: ImageException) {
            written.forEach { it.delete() }; throw e
        } catch (e: OutOfMemoryError) {
            written.forEach { it.delete() }; throw ImageException("Görsel çok büyük.")
        } catch (e: Exception) {
            written.forEach { it.delete() }
            Log.w(TAG, "prepare failed", e)
            throw ImageException("Görsel işlenemedi.")
        }
    }

    private fun write(open: () -> InputStream?, written: MutableList<File>): StoredPhoto {
        val head = ByteArray(16)
        val n = (open() ?: throw ImageException("Görsel açılamadı.")).use { it.read(head).coerceAtLeast(0) }
        ImageMath.detectMime(head.copyOf(n)) ?: throw ImageException("Yalnızca JPEG, PNG ve WebP görseller eklenebilir.")

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (open() ?: throw ImageException("Görsel açılamadı.")).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ImageException("Görsel okunamadı.")

        val exif = try {
            open()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } ?: 1
        } catch (e: Exception) { 1 }

        // inSampleSize: tam cozunurlukte bellege alinmaz (OOM korumasi).
        val opts = BitmapFactory.Options().apply { inSampleSize = ImageMath.sampleSize(bounds.outWidth, bounds.outHeight, MAX_LONG_SIDE) }
        val decoded = (open() ?: throw ImageException("Görsel açılamadı.")).use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw ImageException("Görsel okunamadı.")

        val held = ArrayList<Bitmap>()
        held += decoded
        try {
            val oriented = applyOrientation(flattenAlpha(decoded), exif).also { held += it }
            val (w, h) = ImageMath.fit(oriented.width, oriented.height, MAX_LONG_SIDE)
            val full = if (w == oriented.width && h == oriented.height) oriented else Bitmap.createScaledBitmap(oriented, w, h, true).also { held += it }
            val (tw, th) = ImageMath.fit(full.width, full.height, THUMB_LONG_SIDE)
            val thumb = if (tw == full.width && th == full.height) full else Bitmap.createScaledBitmap(full, tw, th, true).also { held += it }

            dir.mkdirs()
            val base = UUID.randomUUID().toString()
            val fullFile = File(dir, "$base.jpg")
            val thumbFile = File(dir, "${base}_t.jpg")
            written += fullFile; fullFile.writeBytes(jpeg(full, JPEG_QUALITY))
            written += thumbFile; thumbFile.writeBytes(jpeg(thumb, THUMB_QUALITY))
            return StoredPhoto(fullFile.name, thumbFile.name)
        } finally {
            held.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    /** Dosya adi yalniz ad olmali ve klasorumuzde kalmali; aksi halde null. */
    fun fileOrNull(name: String): File? = try {
        val f = File(dir, name)
        if (name.isNotEmpty() && name == f.name && f.canonicalPath.startsWith(dir.canonicalPath + File.separator) && f.isFile) f else null
    } catch (e: Exception) { null }

    /** Dosyalari siler; silinemeyen varsa log + false (sahipsiz sup. sonraki acilista siler). */
    fun deleteFiles(fileName: String, thumbName: String): Boolean {
        var ok = true
        for (n in listOf(fileName, thumbName)) {
            val f = try { File(dir, n).takeIf { n == it.name && n.isNotEmpty() } } catch (e: Exception) { null }
            if (f != null && f.exists() && !f.delete()) {
                ok = false
                Log.w(TAG, "dosya silinemedi: $n (acilista sahipsiz dosya olarak taranir)")
            }
        }
        return ok
    }

    /** Acilista: DB'de referansi olmayan ve en az 60 sn once yazilmis dosyalari siler. Doner: silinen sayisi. */
    fun sweep(referenced: Set<String>, nowMs: Long = System.currentTimeMillis()): Int {
        val files = dir.listFiles()?.filter { it.isFile }?.map { PhotoFileInfo(it.name, it.lastModified()) }.orEmpty()
        var n = 0
        for (name in BodyPhotoLogic.orphans(files, referenced, nowMs)) {
            if (File(dir, name).delete()) n++ else Log.w(TAG, "sahipsiz dosya silinemedi: $name")
        }
        return n
    }

    private fun flattenAlpha(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(src, 0f, 0f, null) }
        src.recycle()
        return out
    }

    private fun applyOrientation(src: Bitmap, exif: Int): Bitmap {
        val (deg, flip) = ImageMath.orientation(exif)
        if (deg == 0 && !flip) return src
        val m = Matrix()
        if (flip) m.postScale(-1f, 1f)
        if (deg != 0) m.postRotate(deg.toFloat())
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    private fun jpeg(b: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    companion object {
        const val DIR_NAME = "body_photos"
        const val MAX_LONG_SIDE = 1600
        const val THUMB_LONG_SIDE = 400
        const val JPEG_QUALITY = 85
        const val THUMB_QUALITY = 75
        private const val TAG = "BodyPhotoStore"
    }
}

/** Kucuk resimler icin sinirli boyutlu yukleme ve basit bellek onbellegi (bagimlilik yok). */
object PhotoBitmaps {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 12).toInt().coerceAtMost(48 * 1024 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Onbellekten ya da diskten; uzun kenar en az [reqLong] kalacak sekilde kucultulerek cozulur. */
    fun load(file: File, reqLong: Int): Bitmap? {
        val key = file.name + "@" + reqLong
        cache.get(key)?.let { return it }
        return decode(file, reqLong)?.also { cache.put(key, it) }
    }

    /** Onbellegi kullanmadan (tam ekran gorsel). */
    fun decode(file: File, reqLong: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) null
        else BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = ImageMath.sampleSize(bounds.outWidth, bounds.outHeight, reqLong) })
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
}
