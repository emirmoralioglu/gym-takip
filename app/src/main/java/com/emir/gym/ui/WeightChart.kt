package com.emir.gym.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.emir.gym.R
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.WeightChartLogic
import com.emir.gym.data.WeightRange
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.ChipRow
import com.emir.gym.ui.components.UiFormat
import com.emir.gym.ui.theme.GymTheme
import com.emir.gym.ui.theme.tabular
import java.time.LocalDate

/**
 * Kilo grafigi: y ekseninde min/max etiketleri, 7 gunluk hareketli ortalama cizgisi, aralik secici (4 hf / 12 hf / tumu).
 * [series] tarihe gore artan tum tartilar.
 */
@Composable
fun WeightChartCard(series: List<BodyWeight>, modifier: Modifier = Modifier, title: String = stringResource(R.string.wchart_title)) {
    var rangeIdx by rememberSaveable { mutableIntStateOf(1) }
    val range = WeightRange.entries[rangeIdx]
    val today = LocalDate.now().toEpochDay()
    val clean = remember(series) { WeightChartLogic.clean(series) }
    val avgAll = remember(clean) { WeightChartLogic.movingAverage(clean) }
    // Ortalama tam seriden hesaplanir, sonra aralikla dilimlenir (pencere basinda eksik kalmasin).
    val visible = remember(clean, avgAll, range, today) {
        val keep = WeightChartLogic.inRange(clean, range, today).map { it.epochDay }.toSet()
        clean.indices.filter { clean[it].epochDay in keep }
    }
    val pts = visible.map { clean[it] }
    val avg = visible.map { avgAll[it] }
    val scheme = MaterialTheme.colorScheme
    val c = GymTheme.colors
    val lo = if (pts.isEmpty()) 0.0 else minOf(pts.minOf { it.kg }, avg.min())
    val hi = if (pts.isEmpty()) 0.0 else maxOf(pts.maxOf { it.kg }, avg.max())
    val desc = stringResource(R.string.wchart_desc, pts.size)
    val labels = listOf(R.string.wchart_4w, R.string.wchart_12w, R.string.wchart_all).map { stringResource(it) }

    AppCard(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, modifier = Modifier.weight(1f), maxLines = 1)
            pts.lastOrNull()?.let {
                Text(stringResource(R.string.wchart_last, UiFormat.number(it.kg)), style = MaterialTheme.typography.labelMedium.tabular(), color = scheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        ChipRow(labels, rangeIdx, { rangeIdx = it })
        Spacer(Modifier.height(12.dp))
        if (pts.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.wchart_empty), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            return@AppCard
        }
        Row(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = desc }) {
            Column(Modifier.width(44.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Text(UiFormat.number(hi, 1), style = MaterialTheme.typography.labelSmall.tabular(), color = scheme.onSurfaceVariant, maxLines = 1)
                Text(UiFormat.number(lo, 1), style = MaterialTheme.typography.labelSmall.tabular(), color = scheme.onSurfaceVariant, maxLines = 1)
            }
            Canvas(Modifier.weight(1f).fillMaxSize()) {
                val w = size.width
                val h = size.height
                val pad = 6.dp.toPx()
                val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))
                listOf(pad, h - pad).forEach { y -> drawLine(c.chartGrid, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx(), pathEffect = dash) }
                val d0 = pts.first().epochDay
                val span = (pts.last().epochDay - d0).coerceAtLeast(1L).toFloat()
                val vr = (hi - lo).takeIf { it > 0.0 } ?: 1.0
                fun x(day: Long) = if (pts.size == 1) w / 2 else pad + (w - 2 * pad) * (day - d0) / span
                fun y(v: Double) = if (hi == lo) h / 2 else (pad + (h - 2 * pad) * (1.0 - (v - lo) / vr)).toFloat()
                fun line(values: List<Double>, color: androidx.compose.ui.graphics.Color, width: Float, effect: PathEffect?) {
                    for (i in 1 until pts.size) {
                        drawLine(color, Offset(x(pts[i - 1].epochDay), y(values[i - 1])), Offset(x(pts[i].epochDay), y(values[i])), strokeWidth = width, cap = StrokeCap.Round, pathEffect = effect)
                    }
                }
                val raw = pts.map { it.kg }
                line(raw, c.chartLine, 2.dp.toPx(), null)
                line(avg, c.pr, 2.dp.toPx(), PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())))
                pts.forEachIndexed { i, p -> drawCircle(c.chartLine, radius = 2.5.dp.toPx(), center = Offset(x(p.epochDay), y(raw[i]))) }
                drawCircle(c.accent, radius = 4.dp.toPx(), center = Offset(x(pts.last().epochDay), y(raw.last())))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(start = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(LocalDate.ofEpochDay(pts.first().epochDay).format(ShortDateFmt), style = MaterialTheme.typography.labelSmall.tabular(), color = scheme.onSurfaceVariant)
            Text(LocalDate.ofEpochDay(pts.last().epochDay).format(ShortDateFmt), style = MaterialTheme.typography.labelSmall.tabular(), color = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        // Aciklama: kilo (duz) ve 7 gunluk ortalama (kesikli).
        Row(Modifier.padding(start = 44.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.width(14.dp).height(2.dp).padding(0.dp).let { it }) {
                    Canvas(Modifier.fillMaxSize()) { drawLine(c.chartLine, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 2.dp.toPx()) }
                }
                Text(stringResource(R.string.wchart_title), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.width(14.dp).height(2.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawLine(c.pr, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                    }
                }
                Text(stringResource(R.string.wchart_avg), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}
