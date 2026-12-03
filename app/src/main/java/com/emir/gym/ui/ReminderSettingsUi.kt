package com.emir.gym.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.data.ReminderSettings
import com.emir.gym.data.WaterTarget
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.ChipRow
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.theme.GymTheme
import java.time.LocalDate

fun hhmm(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)

/** Ayarlar > Bildirimler altinda su, haftalik ozet ve uyku hatirlatmalari (hepsi ayni izin akisini kullanir). */
@Composable
fun ReminderSettingsSection(vm: GymViewModel) {
    val s by vm.reminders.collectAsState()
    val goals by vm.goals.collectAsState()
    val activities by vm.activities.collectAsState()
    val access = rememberNotifAccess()
    // Acarken izin yoksa izin akisi calisir; ayar yine de kaydedilir (izin gelince hatirlatmalar baslar).
    fun toggle(next: ReminderSettings, turningOn: Boolean) {
        if (vm.updateReminders(next) && turningOn && !access.enabled) access.enableAction()
    }
    if (!access.enabled) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.rem_notif_off), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            SecondaryButton(stringResource(R.string.rem_notif_allow), onClick = access.enableAction, modifier = Modifier.fillMaxWidth())
        }
    }
    MorningBriefCard(vm, s, ::toggle)
    WaterReminderCard(vm, s, goals.waterMl, activities, ::toggle)
    WeeklyReminderCard(s, ::toggle, vm)
    SleepReminderCard(s, ::toggle, vm)
    Text(stringResource(R.string.rem_section_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Saat dugmesi: dokununca TimeInput diyalogu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeButton(label: String, minute: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    SecondaryButton("$label  ${hhmm(minute)}", onClick = { open = true }, modifier = modifier)
    if (open) {
        val st = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.rem_pick_time)) },
            text = { TimeInput(st) },
            confirmButton = { TextButton(onClick = { onPick(st.hour * 60 + st.minute); open = false }) { Text(stringResource(R.string.action_ok)) } },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.rem_cancel)) } },
        )
    }
}

@Composable
private fun WaterReminderCard(
    vm: GymViewModel,
    s: ReminderSettings,
    baseGoal: Int,
    activities: List<com.emir.gym.data.ActivityLog>,
    toggle: (ReminderSettings, Boolean) -> Unit,
) {
    var start by remember(s.waterStartMin) { mutableStateOf(s.waterStartMin) }
    var end by remember(s.waterEndMin) { mutableStateOf(s.waterEndMin) }
    var interval by remember(s.waterIntervalMin) { mutableStateOf(s.waterIntervalMin.toString()) }
    var amount by remember(s.waterAmountMl) { mutableStateOf(s.waterAmountMl.toString()) }
    val goal = WaterTarget.forDay(baseGoal, s.creatine, LocalDate.now().toEpochDay(), activities)
    val savedMsg = stringResource(R.string.rem_saved)
    AppCard(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.rem_water_switch), s.waterEnabled) { toggle(s.copy(waterEnabled = it), it) }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TimeButton(stringResource(R.string.rem_from), start, { start = it }, Modifier.weight(1f))
                TimeButton(stringResource(R.string.rem_to), end, { end = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GymField(interval, { interval = it.filter(Char::isDigit).take(3) }, stringResource(R.string.rem_interval), Modifier.weight(1f), keyboardType = KeyboardType.Number, suffix = stringResource(R.string.rem_unit_min))
                GymField(amount, { amount = it.filter(Char::isDigit).take(4) }, stringResource(R.string.rem_amount), Modifier.weight(1f), keyboardType = KeyboardType.Number, suffix = stringResource(R.string.rem_unit_ml))
            }
            SwitchRowSmall(stringResource(R.string.rem_auto_switch), s.waterAuto) { toggle(s.copy(waterAuto = it), false) }
            Text(stringResource(R.string.rem_auto_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRowSmall(stringResource(R.string.rem_creatine), s.creatine) { toggle(s.copy(creatine = it), false) }
            Text(WaterTarget.describe(goal), style = MaterialTheme.typography.bodyMedium, color = GymTheme.colors.accent)
            SecondaryButton(
                stringResource(R.string.rem_save),
                onClick = {
                    val next = s.copy(waterStartMin = start, waterEndMin = end, waterIntervalMin = interval.toIntOrNull() ?: 0, waterAmountMl = amount.toIntOrNull() ?: 0)
                    if (vm.updateReminders(next)) vm.notify(savedMsg)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.rem_water_note2), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.rem_water_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRowSmall(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun WeeklyReminderCard(s: ReminderSettings, toggle: (ReminderSettings, Boolean) -> Unit, vm: GymViewModel) {
    val days = stringArrayResource(R.array.ui_weekday_short).toList()
    AppCard(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.rem_weekly_switch), s.weeklyEnabled) { toggle(s.copy(weeklyEnabled = it), it) }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChipRow(days, s.weeklyDay - 1, { vm.updateReminders(s.copy(weeklyDay = it + 1)) })
            TimeButton(stringResource(R.string.rem_time), s.weeklyMin, { vm.updateReminders(s.copy(weeklyMin = it)) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SleepReminderCard(s: ReminderSettings, toggle: (ReminderSettings, Boolean) -> Unit, vm: GymViewModel) {
    AppCard(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.rem_sleep_switch), s.sleepEnabled) { toggle(s.copy(sleepEnabled = it), it) }
        Spacer(Modifier.height(10.dp))
        TimeButton(stringResource(R.string.rem_time), s.sleepMin, { vm.updateReminders(s.copy(sleepMin = it)) }, Modifier.fillMaxWidth())
    }
}
