package com.emir.gym.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.data.ReminderSettings
import com.emir.gym.reminder.BriefInput
import com.emir.gym.reminder.MorningBriefLogic
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.SecondaryButton
import java.time.LocalDate

/** Ayarlar > Bildirimler: sabah brifingi (anahtar, saat, onizleme). */
@Composable
fun MorningBriefCard(vm: GymViewModel, s: ReminderSettings, toggle: (ReminderSettings, Boolean) -> Unit) {
    var preview by remember { mutableStateOf(false) }
    AppCard(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.brief_switch), s.briefEnabled) { toggle(s.copy(briefEnabled = it), it) }
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.brief_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TimeButton(stringResource(R.string.brief_time), s.briefMin, { vm.updateReminders(s.copy(briefMin = it)) }, Modifier.fillMaxWidth())
            SecondaryButton(stringResource(R.string.brief_preview), onClick = { preview = true }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (preview) BriefPreviewDialog(vm, s) { preview = false }
}

/** Bugunun brifingini bildirim gondermeden diyalogda gosterir (ayni saf mantik). */
@Composable
private fun BriefPreviewDialog(vm: GymViewModel, s: ReminderSettings, onClose: () -> Unit) {
    val planDays by vm.planDays.collectAsState()
    val planExercises by vm.planExercises.collectAsState()
    val entries by vm.entries.collectAsState()
    val activities by vm.activities.collectAsState()
    val meals by vm.meals.collectAsState()
    val water by vm.waterLogs.collectAsState()
    val weights by vm.bodyWeights.collectAsState()
    val goals by vm.goals.collectAsState()
    val content = remember(planDays, planExercises, entries, activities, meals, water, weights, goals, s.creatine) {
        MorningBriefLogic.compose(
            BriefInput(LocalDate.now(), planDays, planExercises, entries.orEmpty(), activities, meals, water, weights, goals, s.creatine)
        )
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(content.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                content.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface) }
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.brief_preview_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } },
    )
}
