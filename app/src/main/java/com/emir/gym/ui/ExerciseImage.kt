package com.emir.gym.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.emir.gym.data.ExerciseImages

/** Asset'ten WebP okur; bulunamaz/bozuksa null (cokme yok). Kucuk onbellek: liste kaydirirken tekrar cozmez. */
private object ExerciseBitmaps {
    private val cache = LruCache<String, Bitmap>(24)

    fun load(context: Context, path: String): Bitmap? {
        cache.get(path)?.let { return it }
        val bmp = try {
            context.assets.open(path).use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
        if (bmp != null) cache.put(path, bmp)
        return bmp
    }
}

/** Kare kucuk onizleme; resim yoksa yer tutucu ikon. */
@Composable
fun ExerciseThumb(name: String, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bmp = remember(name) { ExerciseImages.assetPath(name)?.let { ExerciseBitmaps.load(context, it) } }
    Box(
        modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(bmp.asImageBitmap(), contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        } else {
            Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Buyuk resim (hareket detayi); resim yoksa hicbir sey cizmez. */
@Composable
fun ExerciseLargeImage(name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bmp = remember(name) { ExerciseImages.assetPath(name)?.let { ExerciseBitmaps.load(context, it) } } ?: return
    Image(
        bmp.asImageBitmap(), contentDescription = name, contentScale = ContentScale.Fit,
        modifier = modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).clip(RoundedCornerShape(12.dp)),
    )
}
