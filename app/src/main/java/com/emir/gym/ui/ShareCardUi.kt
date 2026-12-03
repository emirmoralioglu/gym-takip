package com.emir.gym.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.emir.gym.R
import com.emir.gym.data.ShareCardLogic
import com.emir.gym.data.ShareCardModel
import com.emir.gym.data.WeeklyReport
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.SectionHeader
import java.io.File
import java.util.Locale

/** Karttaki yazilar (kaynaktan cozulmus). */
class ShareCardTexts(
    val appName: String, val workouts: String, val sets: String, val volume: String, val records: String,
    val water: String, val kcal: String, val protein: String, val weight: String, val none: String,
)

private val CardBg = Color(0xFF14171C)
private val CardTile = Color(0xFF1F242B)
private val CardAccent = Color(0xFF5BC0A0)
private val CardText = Color(0xFFF2F4F7)
private val CardMuted = Color(0xFF9AA3AF)

private fun paint(sizePx: Float, color: Color, bold: Boolean, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = sizePx
    this.color = color.toArgb()
    typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    textAlign = align
}

private fun Color.toArgb(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

private fun fmt1(v: Double) = String.format(Locale.US, "%.1f", v)

/** Karti sabit 1080x1350 tasarim uzayinda cizer (tema bagimsiz; onizleme ve PNG ayni fonksiyonu kullanir). */
fun DrawScope.drawShareCard(m: ShareCardModel, t: ShareCardTexts) {
    val fmtDate = java.time.format.DateTimeFormatter.ofPattern("d.MM.yyyy")
    drawRect(CardBg, size = Size(ShareCardLogic.WIDTH_PX.toFloat(), ShareCardLogic.HEIGHT_PX.toFloat()))
    drawRect(CardAccent, topLeft = Offset(0f, 0f), size = Size(ShareCardLogic.WIDTH_PX.toFloat(), 16f))
    drawIntoCanvas { c ->
        val n = c.nativeCanvas
        n.drawText(t.appName, 72f, 150f, paint(76f, CardText, true))
        n.drawText(m.weekStart.format(fmtDate) + " – " + m.weekEnd.format(fmtDate), 72f, 220f, paint(44f, CardAccent, false))
    }
    fun tile(x: Float, y: Float, w: Float, h: Float, label: String, value: String) {
        drawRoundRect(CardTile, Offset(x, y), Size(w, h), CornerRadius(32f, 32f))
        drawIntoCanvas { c ->
            c.nativeCanvas.drawText(value, x + 40f, y + h * 0.58f, paint(84f, CardText, true))
            c.nativeCanvas.drawText(label, x + 40f, y + h * 0.84f, paint(36f, CardMuted, false))
        }
    }
    val w = 456f
    val h = 220f
    val x1 = 72f
    val x2 = 72f + w + 24f
    var y = 280f
    tile(x1, y, w, h, t.workouts, "${m.doneDays}/${m.plannedDays}")
    tile(x2, y, w, h, t.sets, m.totalSets.toString())
    y += h + 24f
    tile(x1, y, w, h, t.volume, String.format(Locale.US, "%,d", m.tonnageKg).replace(',', '.'))
    tile(x2, y, w, h, t.records, m.recordCount.toString())
    y += h + 24f
    tile(x1, y, w, h, t.water, m.waterAvgMl?.toString() ?: t.none)
    tile(x2, y, w, h, t.kcal, m.caloriesAvg?.toString() ?: t.none)
    y += h + 24f
    tile(x1, y, w, h, t.protein, m.proteinAvgG?.toString() ?: t.none)
    if (m.showsBody) {
        val last = m.weightLastKg ?: m.weightFirstKg
        val ch = m.weightChangeKg
        val v = (last?.let { fmt1(it) } ?: t.none) + (ch?.let { "  (" + (if (it > 0) "+" else "") + fmt1(it) + ")" } ?: "")
        drawRoundRect(CardTile, Offset(x2, y), Size(w, h), CornerRadius(32f, 32f))
        drawIntoCanvas { c ->
            c.nativeCanvas.drawText(v, x2 + 40f, y + h * 0.58f, paint(if (ch != null) 56f else 84f, CardText, true))
            c.nativeCanvas.drawText(t.weight, x2 + 40f, y + h * 0.84f, paint(36f, CardMuted, false))
        }
    }
}

/** Sabit boyutta (1080x1350) Bitmap uretir; ekran yogunlugundan bagimsiz. */
fun renderShareCardBitmap(m: ShareCardModel, t: ShareCardTexts): Bitmap {
    val img = ImageBitmap(ShareCardLogic.WIDTH_PX, ShareCardLogic.HEIGHT_PX)
    val scope = CanvasDrawScope()
    scope.draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(img), Size(ShareCardLogic.WIDTH_PX.toFloat(), ShareCardLogic.HEIGHT_PX.toFloat())) {
        drawShareCard(m, t)
    }
    return img.asAndroidBitmap()
}

/**
 * Eski kart PNG'lerini siler, yenisini cacheDir/sharecard altina yazar ve dosyayi dondurur.
 * Hata olursa istisna firlatir (cagiran kullaniciya bildirir; sessiz basari yok).
 */
fun writeShareCardPng(ctx: Context, m: ShareCardModel, t: ShareCardTexts): File {
    val dir = File(ctx.cacheDir, ShareCardLogic.DIR).apply { mkdirs() }
    ShareCardLogic.staleFiles(dir.list()?.toList().orEmpty()).forEach { File(dir, it).delete() }
    val f = File(dir, ShareCardLogic.fileName(m.weekStart))
    val bmp = renderShareCardBitmap(m, t)
    try {
        f.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) { "png" } }
    } finally {
        bmp.recycle()
    }
    return f
}

private fun shareCard(ctx: Context, m: ShareCardModel, t: ShareCardTexts, chooserTitle: String) {
    val f = writeShareCardPng(ctx, m, t)
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Haftalik rapor ekraninin altindaki 'Ozet karti' bolumu: kucuk onizleme, kilo anahtari, Paylas. */
@Composable
fun ShareCardSection(r: WeeklyReport) {
    val ctx = LocalContext.current
    var includeBody by rememberSaveable { mutableStateOf(false) }
    val model = remember(r, includeBody) { ShareCardLogic.build(r, includeBody) }
    val t = ShareCardTexts(
        stringResource(R.string.sc_app_name), stringResource(R.string.sc_workouts), stringResource(R.string.sc_sets),
        stringResource(R.string.sc_volume), stringResource(R.string.sc_records), stringResource(R.string.sc_water),
        stringResource(R.string.sc_kcal), stringResource(R.string.sc_protein), stringResource(R.string.sc_weight),
        stringResource(R.string.sc_none),
    )
    val chooser = stringResource(R.string.sc_share_chooser)
    val errText = stringResource(R.string.sc_share_error)
    SectionHeader(stringResource(R.string.sc_title))
    AppCard(Modifier.fillMaxWidth()) {
        if (!r.hasData) {
            Text(stringResource(R.string.sc_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@AppCard
        }
        Canvas(Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(ShareCardLogic.WIDTH_PX.toFloat() / ShareCardLogic.HEIGHT_PX)) {
            scale(size.width / ShareCardLogic.WIDTH_PX, pivot = Offset.Zero) { drawShareCard(model, t) }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sc_body_toggle), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Switch(checked = includeBody, onCheckedChange = { includeBody = it })
        }
        Spacer(Modifier.height(8.dp))
        PrimaryButton(
            stringResource(R.string.sc_share),
            onClick = {
                try {
                    shareCard(ctx, model, t, chooser)
                } catch (e: Exception) {
                    Toast.makeText(ctx, errText, Toast.LENGTH_LONG).show()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
