package com.emir.gym.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.assistant.AssistantError
import com.emir.gym.assistant.OneShot
import com.emir.gym.assistant.OneShotResult
import com.emir.gym.data.RangeStatus
import com.emir.gym.data.WeeklyReport
import com.emir.gym.data.WeeklyReportLogic
import com.emir.gym.data.WeeklyStats
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.components.SectionHeader
import com.emir.gym.ui.components.UiFormat
import com.emir.gym.ui.theme.GymTheme
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Hafta basina asistan yorumu (SharedPreferences; sohbet gecmisine yazilmaz). */
class WeeklyCommentStore(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("weekly_report", Context.MODE_PRIVATE)
    fun get(weekStart: LocalDate): String? = p.getString("comment_${weekStart.toEpochDay()}", null)
    fun put(weekStart: LocalDate, text: String) { p.edit().putString("comment_${weekStart.toEpochDay()}", text).apply() }
}

/** Gecen haftanin ozet raporu (Haftalik sekmesinin ustundeki kart ve detay ayni hesabi kullanir). */
@Composable
fun rememberReport(vm: GymViewModel, weekStart: LocalDate): WeeklyReport? {
    val entries by vm.entries.collectAsState()
    val days by vm.planDays.collectAsState()
    val activities by vm.activities.collectAsState()
    val meals by vm.meals.collectAsState()
    val water by vm.waterLogs.collectAsState()
    val weights by vm.bodyWeights.collectAsState()
    val goals by vm.goals.collectAsState()
    val reminders by vm.reminders.collectAsState()
    val list = entries ?: return null
    val today = LocalDate.now()
    return remember(weekStart, list, days, activities, meals, water, weights, goals, reminders.creatine, today) {
        WeeklyReportLogic.compute(weekStart, today, list, days, activities, meals, water, weights, goals, reminders.creatine)
    }
}

/** Haftalik sekmenin ustundeki 'Haftalik ozet' karti: gecen haftanin kisa ozeti + 'Tumunu gor'. */
@Composable
fun WeeklyReportCard(vm: GymViewModel, onOpen: () -> Unit) {
    val last = WeeklyStats.weekStart(LocalDate.now()).minusWeeks(1)
    val r = rememberReport(vm, last)
    AppCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.rep_card_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    stringResource(R.string.rep_card_last) + " · " + last.format(ShortDateFmt) + "–" + last.plusDays(6).format(ShortDateFmt),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpen) { Text(stringResource(R.string.rep_see_all), color = GymTheme.colors.accent) }
        }
        Spacer(Modifier.height(6.dp))
        when {
            r == null -> Unit
            !r.hasData -> Text(stringResource(R.string.rep_card_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Text(
                stringResource(R.string.rep_days_done, r.doneDays, r.plannedDays) + " · " + stringResource(R.string.rep_sets, r.totalSets) +
                    " · " + stringResource(R.string.rep_tonnage, UiFormat.grouped(r.tonnageKg.roundToInt().toLong())),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun Line(text: String, muted: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

/** Haftalik rapor detayi: hafta secici, bolumler, oneriler, asistan yorumu. */
@Composable
fun WeeklyReportScreen(vm: GymViewModel, onBack: () -> Unit, onOpenAssistantSettings: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val today = LocalDate.now()
    val thisStart = WeeklyStats.weekStart(today)
    var startDay by rememberSaveable { mutableLongStateOf(thisStart.toEpochDay()) }
    val weekStart = LocalDate.ofEpochDay(startDay)
    val r = rememberReport(vm, weekStart)
    val store = remember { WeeklyCommentStore(ctx) }
    var comment by remember(startDay) { mutableStateOf(store.get(weekStart)) }
    var err by remember(startDay) { mutableStateOf<AssistantError?>(null) }
    var loading by remember { mutableStateOf(false) }
    var remaining by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹", style = MaterialTheme.typography.titleLarge) }
            Text(stringResource(R.string.rep_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { startDay -= 7 }) { Text("‹ " + stringResource(R.string.rep_prev)) }
            Text(weekStart.format(ShortDateFmt) + "–" + weekStart.plusDays(6).format(ShortDateFmt), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            TextButton(onClick = { startDay += 7 }, enabled = weekStart.isBefore(thisStart)) { Text(stringResource(R.string.rep_next) + " ›") }
        }
        if (r == null) {
            Text(stringResource(R.string.screens_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@ScreenColumn
        }
        if (!r.hasData) {
            AppCard(Modifier.fillMaxWidth()) { Line(stringResource(R.string.rep_empty), muted = true) }
        } else {
            SectionHeader(stringResource(R.string.rep_sec_workout))
            AppCard(Modifier.fillMaxWidth()) {
                Line(stringResource(R.string.rep_days_done, r.doneDays, r.plannedDays))
                if (r.missedDays.isNotEmpty()) Line(stringResource(R.string.rep_missed, r.missedDays.size), muted = true)
                Line(stringResource(R.string.rep_sets, r.totalSets) + " · " + stringResource(R.string.rep_tonnage, UiFormat.grouped(r.tonnageKg.roundToInt().toLong())))
                Line(
                    r.tonnageDeltaPct?.let { stringResource(R.string.rep_vs_last, if (it > 0) "+%$it" else "%$it") } ?: stringResource(R.string.rep_no_last),
                    muted = true,
                )
                Line(
                    if (r.recordExercises.isEmpty()) stringResource(R.string.rep_no_records) else stringResource(R.string.rep_records, r.recordExercises.joinToString(", ")),
                    muted = r.recordExercises.isEmpty(),
                )
            }
            SectionHeader(stringResource(R.string.rep_sec_nutrition))
            AppCard(Modifier.fillMaxWidth()) {
                if (r.proteinAvgG == null && r.caloriesAvg == null) Line(stringResource(R.string.rep_no_meals), muted = true)
                r.proteinAvgG?.let {
                    Line(stringResource(R.string.rep_protein, it.roundToInt(), r.proteinDays))
                    val range = r.proteinRange
                    if (range != null) {
                        Line(stringResource(R.string.rep_protein_target, range.start.roundToInt(), range.endInclusive.roundToInt()) + " · " + stringResource(
                            when (r.proteinStatus) {
                                RangeStatus.BELOW -> R.string.rep_protein_below
                                RangeStatus.ABOVE -> R.string.rep_protein_above
                                else -> R.string.rep_protein_in
                            }
                        ), muted = true)
                    } else Line(stringResource(R.string.rep_protein_no_target), muted = true)
                }
                r.caloriesAvg?.let { Line(stringResource(R.string.rep_kcal, it, r.calorieDays)) }
            }
            SectionHeader(stringResource(R.string.rep_sec_water))
            AppCard(Modifier.fillMaxWidth()) {
                if (r.waterAvgMl == null) Line(stringResource(R.string.rep_no_water), muted = true)
                else {
                    Line(stringResource(R.string.rep_water, r.waterAvgMl, r.waterDays))
                    r.waterGoalAvgMl?.let { Line(stringResource(R.string.rep_water_goal, it), muted = true) }
                }
            }
            SectionHeader(stringResource(R.string.rep_sec_body))
            AppCard(Modifier.fillMaxWidth()) {
                val ch = r.weightChangeKg
                when {
                    ch != null -> Line(stringResource(R.string.rep_weight_change, UiFormat.number(r.weightFirstKg ?: 0.0, 1), UiFormat.number(r.weightLastKg ?: 0.0, 1), (if (ch > 0) "+" else "") + UiFormat.number(ch, 1)))
                    r.weightLastKg != null -> Line(stringResource(R.string.rep_weight_single, UiFormat.number(r.weightLastKg, 1)))
                    else -> Line(stringResource(R.string.rep_no_weight), muted = true)
                }
            }
            SectionHeader(stringResource(R.string.rep_sec_activity))
            AppCard(Modifier.fillMaxWidth()) {
                Line(stringResource(R.string.rep_swim, r.swimMinutes, r.swimDistanceM))
                Line(stringResource(R.string.rep_sauna, r.saunaMinutes, r.steamMinutes))
            }
            SectionHeader(stringResource(R.string.rep_sec_tips))
            AppCard(Modifier.fillMaxWidth()) {
                if (r.tips.isEmpty()) Line(stringResource(R.string.rep_no_tips), muted = true)
                r.tips.forEachIndexed { i, t ->
                    if (i > 0) Spacer(Modifier.height(6.dp))
                    Line("• $t")
                }
            }
        }

        ShareCardSection(r)

        SectionHeader(stringResource(R.string.rep_ai_title))
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.rep_ai_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            comment?.let {
                Line(it)
                Spacer(Modifier.height(10.dp))
            }
            err?.let { e ->
                Text(
                    if (e.kind == AssistantError.Kind.NO_KEY) stringResource(R.string.rep_ai_no_key) else e.message,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                if (e.kind == AssistantError.Kind.NO_KEY) {
                    SecondaryButton(stringResource(R.string.rep_ai_open_settings), onClick = onOpenAssistantSettings, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (!r.hasData) Line(stringResource(R.string.rep_ai_empty_week), muted = true)
            else if (loading) Line(stringResource(R.string.rep_ai_loading), muted = true)
            else PrimaryButton(
                stringResource(if (comment == null) R.string.rep_ai_button else R.string.rep_ai_refresh),
                onClick = {
                    loading = true
                    err = null
                    val ws = weekStart
                    val text = WeeklyReportLogic.summaryText(r)
                    scope.launch {
                        // Yalniz kullanici basinca: hesaplanan sayilar tek istekle gider (fotograf yok, sohbete yazilmaz).
                        val a = vm.assistant
                        when (val res = a.oneShot(OneShot.WEEKLY_SYSTEM, text)) {
                            is OneShotResult.Ok -> { store.put(ws, res.text); if (ws == weekStart) comment = res.text }
                            is OneShotResult.Err -> err = res.error
                        }
                        remaining = a.remainingRequests()
                        loading = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            remaining?.let {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.rep_ai_remaining, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
