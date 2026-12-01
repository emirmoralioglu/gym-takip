package com.emir.gym.ui

import android.content.res.Configuration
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.FormResult
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.EmptyState
import com.emir.gym.ui.components.GymIcons
import com.emir.gym.ui.components.UiFormat
import com.emir.gym.ui.theme.NumberStyles
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Ilerleme > Gecmis: tum antrenman ve aktivite kayitlari, ay basliklariyla; duzenle / sil / gunu sil. */
/** Duzenle / ekle / sil / gunu sil diyaloglarinin durumu; liste ve takvim ayni yolu kullanir. */
class HistoryActionState {
    var editing by mutableStateOf<WorkoutEntry?>(null)
    /** Takvimden "Bu gune kayit ekle": secili gun. */
    var addingDay by mutableStateOf<Long?>(null)
    var deleting by mutableStateOf<WorkoutEntry?>(null)
    var deletingAct by mutableStateOf<ActivityLog?>(null)
    var dayStep1 by mutableStateOf<Long?>(null)
    var dayStep2 by mutableStateOf<Pair<Long, DaySummary>?>(null)
}

/** Ilerleme > Gecmis > Liste: tum antrenman ve aktivite kayitlari, ay basliklariyla; duzenle / sil / gunu sil. */
@Composable
fun ColumnScope.HistoryAllSection(vm: GymViewModel, entries: List<WorkoutEntry>) {
    val activities by vm.activities.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val st = remember { HistoryActionState() }
    val months = remember(entries, activities, query) { HistoryAllLogic.group(entries, activities, query) }
    val monthNames = stringArrayResource(R.array.history_months)

    GymField(query, { query = it }, stringResource(R.string.history_search))
    if (months.isEmpty()) {
        val searching = query.isNotBlank()
        EmptyState(
            title = stringResource(if (searching) R.string.history_no_match_title else R.string.history_empty_title),
            message = stringResource(if (searching) R.string.history_no_match_message else R.string.history_empty_message),
            icon = GymIcons.Today,
        )
    } else {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            months.forEach { m ->
                item(key = "m${m.year}-${m.month}") {
                    Text(
                        "${monthNames[(m.month - 1).coerceIn(0, 11)]} ${m.year}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(m.days, key = { "d${it.epochDay}" }) { day ->
                    HistoryDayCard(
                        day, monthNames,
                        onEdit = { st.editing = it },
                        onDelete = { st.deleting = it },
                        onDeleteActivity = { st.deletingAct = it },
                        onDeleteDay = if (HistoryAllLogic.canDeleteDay(query)) ({ st.dayStep1 = day.epochDay }) else null,
                    )
                }
            }
        }
    }
    // Diyaloglar liste disinda tutulur: satir yeniden kullanilsa da durum kaybolmaz.
    HistoryDialogs(vm, entries, activities, st)
}

/** Duzenleme, ekleme, silme ve iki asamali "gunu sil" diyaloglari (mevcut vm yollariyla). */
@Composable
fun HistoryDialogs(vm: GymViewModel, entries: List<WorkoutEntry>, activities: List<ActivityLog>, st: HistoryActionState) {
    val custom by vm.customExercises.collectAsState()
    val monthNames = stringArrayResource(R.array.history_months)
    st.editing?.let { e ->
        HistoryEditDialog(
            entry = e, custom = custom, vm = vm,
            onSave = { vm.save(it); st.editing = null },
            onDismiss = { st.editing = null },
        )
    }
    st.addingDay?.let { d ->
        HistoryEditDialog(
            entry = WorkoutEntry(epochDay = d, exercise = "", sets = 0, reps = 0, weightKg = 0.0), custom = custom, vm = vm,
            title = stringResource(R.string.calendar_add_title),
            onSave = { vm.save(it); st.addingDay = null },
            onDismiss = { st.addingDay = null },
        )
    }
    st.deleting?.let { e ->
        ConfirmDialog(
            title = stringResource(R.string.screens_delete_record_title),
            text = stringResource(R.string.history_delete_entry_text, HistoryAllLogic.entryLabel(e)),
            confirmLabel = stringResource(R.string.screens_delete),
            onConfirm = { st.deleting = null; vm.delete(e) },
            onDismiss = { st.deleting = null },
        )
    }
    st.deletingAct?.let { a ->
        ConfirmDialog(
            title = stringResource(R.string.screens_delete_record_title),
            text = stringResource(R.string.screens_delete_activity_text, activityLabel(a.type), a.minutes),
            confirmLabel = stringResource(R.string.screens_delete),
            onConfirm = { st.deletingAct = null; vm.deleteActivity(a) },
            onDismiss = { st.deletingAct = null },
        )
    }
    st.dayStep1?.let { d ->
        // Sayilar her seferinde guncel listeden okunur (iki asamali onay arasinda degisebilir).
        val s = HistoryAllLogic.daySummary(d, entries, activities)
        ConfirmDialog(
            title = stringResource(R.string.history_delete_day_title),
            text = stringResource(R.string.history_delete_day_text, dayLabel(LocalDate.ofEpochDay(d), monthNames), s.entryCount, s.activityCount),
            confirmLabel = stringResource(R.string.history_delete_day_continue),
            onConfirm = { st.dayStep1 = null; st.dayStep2 = d to s },
            onDismiss = { st.dayStep1 = null },
        )
    }
    st.dayStep2?.let { (d, shown) ->
        val mismatchMsg = stringResource(R.string.history_delete_day_changed)
        ConfirmDialog(
            title = stringResource(R.string.history_delete_day_title2),
            text = stringResource(R.string.history_delete_day_text2, dayLabel(LocalDate.ofEpochDay(d), monthNames), shown.entryCount, shown.activityCount),
            confirmLabel = stringResource(R.string.history_delete_day_confirm),
            onConfirm = {
                st.dayStep2 = null
                // Silme aninda sayilar degismisse silinmez; guncel sayiyla yeniden onay istenir.
                vm.deleteDay(d, shown) { vm.notify(mismatchMsg); st.dayStep1 = d }
            },
            onDismiss = { st.dayStep2 = null },
        )
    }
}

@Composable
internal fun dayLabel(date: LocalDate, monthNames: Array<String>): String =
    "${date.dayOfMonth} ${monthNames[date.monthValue - 1]} ${date.year} · ${weekdayName(date.dayOfWeek.value)}"

@Composable
internal fun HistoryDayCard(
    day: HistoryDay,
    monthNames: Array<String>,
    onEdit: (WorkoutEntry) -> Unit,
    onDelete: (WorkoutEntry) -> Unit,
    onDeleteActivity: (ActivityLog) -> Unit,
    onDeleteDay: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dayLabel(day.date, monthNames), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                val summary = if (day.entries.isNotEmpty()) {
                    stringResource(R.string.history_day_summary, UiFormat.grouped(Math.round(day.tonnage)), day.entries.size)
                } else {
                    stringResource(R.string.history_day_activity_only, day.activities.size)
                }
                Text(summary, style = NumberStyles.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onDeleteDay != null) Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.history_day_menu))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.history_delete_day), color = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; onDeleteDay.invoke() },
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        day.entries.forEach { e ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable { onEdit(e) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(ExerciseCatalog.displayName(e.exercise), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    val kg = if (e.weightKg > 0.0) " @ ${UiFormat.number(e.weightKg)}" else ""
                    Text("${e.sets}×${e.reps}$kg", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (e.note.isNotBlank()) {
                        Text(e.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = { onEdit(e) }) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.calendar_edit))
                }
                IconButton(onClick = { onDelete(e) }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.screens_delete))
                }
            }
        }
        day.activities.forEach { a ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(activityLabel(a.type), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    val detail = listOfNotNull(
                        stringResource(R.string.screens_minutes, UiFormat.grouped(a.minutes.toLong())),
                        a.distanceM?.let { stringResource(R.string.screens_meters, UiFormat.grouped(it.toLong())) },
                        a.note.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { onDeleteActivity(a) }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.screens_delete))
                }
            }
        }
    }
}

/** Kayit duzenleme: hareket (listeden ya da serbest metin), set, tekrar, kg, not ve tarih. Kayit mevcut vm.save yoluyla yazilir. */
@Composable
private fun HistoryEditDialog(
    entry: WorkoutEntry,
    custom: List<com.emir.gym.data.CustomExercise>,
    vm: GymViewModel,
    onSave: (WorkoutEntry) -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
) {
    val today = remember { LocalDate.now().toEpochDay() }
    var exercise by remember { mutableStateOf(entry.exercise) }
    var pickedGroup by remember { mutableStateOf<String?>(null) }
    // Ekleme kipi (hareket adi bos, id 0): alanlar bos baslar.
    val isNew = entry.id == 0L && entry.exercise.isBlank()
    var sets by remember { mutableStateOf(if (isNew) "" else entry.sets.toString()) }
    var reps by remember { mutableStateOf(if (isNew) "" else entry.reps.toString()) }
    var kg by remember { mutableStateOf(if (isNew) "" else FolderLogic.kgText(entry.weightKg)) }
    var note by remember { mutableStateOf(entry.note) }
    var day by remember { mutableStateOf(entry.epochDay) }
    var error by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    val monthNames = stringArrayResource(R.array.history_months)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title ?: stringResource(R.string.history_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GymField(exercise, { exercise = it; pickedGroup = null; error = null }, stringResource(R.string.history_exercise_field))
                TextButton(onClick = { picking = true }) { Text(stringResource(R.string.history_pick_exercise)) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GymField(sets, { sets = UiFormat.sanitizeReps(it); error = null }, stringResource(R.string.screens_sets), Modifier.weight(1f), KeyboardType.Number)
                    GymField(reps, { reps = UiFormat.sanitizeReps(it); error = null }, stringResource(R.string.screens_reps), Modifier.weight(1f), KeyboardType.Number)
                }
                GymField(kg, { kg = UiFormat.sanitizeKg(it); error = null }, stringResource(R.string.screens_kg_field), keyboardType = KeyboardType.Decimal, suffix = stringResource(R.string.screens_kg))
                GymField(note, { note = it }, stringResource(R.string.screens_note))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.history_date_field), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(dayLabel(LocalDate.ofEpochDay(day), monthNames), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                    TextButton(onClick = { pickDate = true }) { Text(stringResource(R.string.history_pick_date)) }
                }
                Text(stringResource(R.string.history_edit_group_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (val r = HistoryAllLogic.validateEdit(entry, day, today, exercise, sets, reps, kg, note, pickedGroup)) {
                    is FormResult.Ok -> onSave(r.entry)
                    is FormResult.Error -> error = r.message
                }
            }) { Text(stringResource(R.string.screens_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (picking) {
        ExercisePickerDialog(
            custom = custom,
            onPick = { name, group -> exercise = name; pickedGroup = group?.name ?: ""; picking = false; error = null },
            onAddCustom = vm::addCustomExercise,
            onDismiss = { picking = false },
        )
    }
    if (pickDate) {
        HistoryDatePicker(day, today, onPick = { day = it; pickDate = false; error = null }, onDismiss = { pickDate = false })
    }
}

/** Turkce gorunumlu tarih secici; bugunden sonrasi secilemez. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryDatePicker(epochDay: Long, todayDay: Long, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val cfg = remember(context) { Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag("tr-TR")) } }
    val trContext = remember(context) { context.createConfigurationContext(cfg) }
    CompositionLocalProvider(LocalContext provides trContext, LocalConfiguration provides cfg) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = epochDay * 86_400_000L,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    NutritionUi.utcMillisToEpochDay(utcTimeMillis) <= todayDay

                override fun isSelectableYear(year: Int): Boolean = year <= LocalDate.ofEpochDay(todayDay).year
            },
        )
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = { state.selectedDateMillis?.let { onPick(NutritionUi.clampToToday(NutritionUi.utcMillisToEpochDay(it), todayDay)) } },
                ) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        ) {
            val shown = state.selectedDateMillis?.let {
                LocalDate.ofEpochDay(NutritionUi.utcMillisToEpochDay(it)).format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("tr-TR")))
            }.orEmpty()
            DatePicker(
                state,
                title = { Text(stringResource(R.string.body_pick_date), Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp), style = MaterialTheme.typography.labelLarge) },
                headline = { Text(shown, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.headlineMedium) },
                showModeToggle = false,
            )
        }
    }
}
