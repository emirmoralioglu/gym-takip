package com.emir.gym.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.GymChip
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.UiFormat
import com.emir.gym.ui.theme.GymTheme
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToLong

/** Takvim | Liste gecisi (cip ici). */
@Composable
fun HistoryModeToggle(calendar: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GymChip(stringResource(R.string.calendar_chip_calendar), calendar, { onChange(true) })
        GymChip(stringResource(R.string.calendar_chip_list), !calendar, { onChange(false) })
    }
}

/** Ilerleme > Gecmis > Takvim: ay izgarasi + secili gunun kayitlari (duzenle / sil / gunu sil / ekle). */
@Composable
fun ColumnScope.HistoryCalendarSection(vm: GymViewModel, entries: List<WorkoutEntry>) {
    val activities by vm.activities.collectAsState()
    val monthNames = stringArrayResource(R.array.history_months)
    val today = remember { LocalDate.now() }
    val infos = remember(entries, activities) { HistoryCalendarLogic.dayInfos(entries, activities) }
    val earliest = remember(infos) { HistoryCalendarLogic.earliestMonth(infos, today) }
    var monthIdx by rememberSaveable { mutableLongStateOf(YearMonth.from(today).let { it.year * 12L + it.monthValue - 1 }) }
    var selected by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val shown = HistoryCalendarLogic.clampMonth(YearMonth.of((monthIdx / 12).toInt(), (monthIdx % 12).toInt() + 1), earliest, today)
    val st = remember { HistoryActionState() }

    AppCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val canPrev = HistoryCalendarLogic.canGoPrev(shown, earliest)
            val canNext = HistoryCalendarLogic.canGoNext(shown, today)
            IconButton(onClick = { monthIdx = shown.year * 12L + shown.monthValue - 2 }, enabled = canPrev) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.calendar_prev_month), Modifier.alpha(if (canPrev) 1f else 0.3f))
            }
            Text(
                "${monthNames[shown.monthValue - 1]} ${shown.year}",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            IconButton(onClick = { monthIdx = shown.year * 12L + shown.monthValue }, enabled = canNext) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.calendar_next_month), Modifier.alpha(if (canNext) 1f else 0.3f))
            }
        }
        val dow = stringArrayResource(R.array.calendar_weekdays_short)
        Row(Modifier.fillMaxWidth()) {
            dow.forEach {
                Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
        Spacer(Modifier.height(4.dp))
        val weeks = remember(shown, infos, today) { HistoryCalendarLogic.buildMonth(shown, today, infos) }
        weeks.forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                week.forEach { cell ->
                    if (cell == null) Spacer(Modifier.weight(1f).height(44.dp))
                    else DayCell(cell, cell.epochDay == selected, monthNames[shown.monthValue - 1], Modifier.weight(1f)) { selected = cell.epochDay }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val sum = HistoryCalendarLogic.monthSummary(shown, infos)
        val label = if (shown == YearMonth.from(today)) stringResource(R.string.calendar_this_month) else monthNames[shown.monthValue - 1]
        Text(
            stringResource(R.string.calendar_summary, label, sum.workoutDays, UiFormat.grouped(sum.tonnage.roundToLong())),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(stringResource(R.string.calendar_legend), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    // Secili gun: gelecek gun secilemez (korumali); ay degisse de secim korunur ama yalniz gecmis/bugun.
    val sel = if (HistoryCalendarLogic.isClickable(selected, today.toEpochDay())) selected else today.toEpochDay()
    val day = remember(entries, activities, sel) {
        HistoryAllLogic.group(entries.filter { it.epochDay == sel }, activities.filter { it.epochDay == sel }).firstOrNull()?.days?.firstOrNull()
    }
    if (day == null) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(dayLabel(LocalDate.ofEpochDay(sel), monthNames), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(R.string.calendar_empty_day), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        HistoryDayCard(
            day, monthNames,
            onEdit = { st.editing = it },
            onDelete = { st.deleting = it },
            onDeleteActivity = { st.deletingAct = it },
            onDeleteDay = { st.dayStep1 = day.epochDay },
        )
    }
    PrimaryButton(stringResource(R.string.calendar_add), onClick = { st.addingDay = sel }, modifier = Modifier.fillMaxWidth())
    HistoryDialogs(vm, entries, activities, st)
}

@Composable
private fun DayCell(cell: CalendarCell, selected: Boolean, monthName: String, modifier: Modifier, onClick: () -> Unit) {
    val c = GymTheme.colors
    val scheme = MaterialTheme.colorScheme
    val bg: Color = when (cell.mark) {
        DayMark.WORKOUT_HEAVY -> c.accentFill
        DayMark.WORKOUT_LIGHT -> c.accent.copy(alpha = 0.35f)
        else -> Color.Transparent
    }
    val fg = if (cell.mark == DayMark.WORKOUT_HEAVY) c.onAccentFill else scheme.onSurface
    val total = cell.info?.total ?: 0
    val desc = buildString {
        append(
            when {
                !cell.clickable -> stringResource(R.string.calendar_cell_desc_future, cell.day, monthName)
                total == 0 -> stringResource(R.string.calendar_cell_desc_empty, cell.day, monthName)
                else -> stringResource(R.string.calendar_cell_desc, cell.day, monthName, total)
            },
        )
        if (cell.isToday) append(stringResource(R.string.calendar_today_suffix))
        if (selected) append(stringResource(R.string.calendar_selected_suffix))
    }
    val shape = CircleShape
    Box(
        modifier
            .height(44.dp)
            .alpha(if (cell.clickable) 1f else 0.38f)
            .clip(shape)
            .background(bg, shape)
            .then(
                when {
                    selected -> Modifier.border(2.dp, scheme.onSurface, shape)
                    cell.isToday -> Modifier.border(1.5.dp, c.accent, shape)
                    else -> Modifier
                },
            )
            .then(if (cell.clickable) Modifier.clickable(onClick = onClick) else Modifier)
            .clearAndSetSemantics { contentDescription = desc; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            cell.day.toString(),
            style = MaterialTheme.typography.bodyMedium,
            color = fg,
            fontWeight = if (cell.isToday || cell.mark != DayMark.NONE) FontWeight.Bold else FontWeight.Normal,
        )
        if (cell.mark == DayMark.ACTIVITY_ONLY) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).size(5.dp).background(c.accent, CircleShape))
        }
    }
}
