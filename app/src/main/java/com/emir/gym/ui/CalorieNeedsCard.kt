package com.emir.gym.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.emir.gym.data.ActivityLevel
import com.emir.gym.data.CalorieGoalMode
import com.emir.gym.data.CalorieNeedsLogic
import com.emir.gym.data.CalorieResult
import com.emir.gym.data.NutritionLogic
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.ChipRow
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.theme.GymTheme

/** Beslenme sekmesi: Mifflin-St Jeor ile gunluk kalori ihtiyaci tahmini; sonucu hedef olarak kaydetme. */
@Composable
fun CalorieNeedsCard(vm: GymViewModel, onOpenSettings: () -> Unit) {
    val profile by vm.profile.collectAsState()
    val goals by vm.goals.collectAsState()
    val weights by vm.bodyWeights.collectAsState()
    val choice by vm.calorieChoice.collectAsState()
    val kg = remember(weights, goals.bodyWeightKg) { NutritionLogic.effectiveWeightKg(weights, goals.bodyWeightKg) }
    val result = remember(kg, profile, choice) { CalorieNeedsLogic.compute(kg, profile, choice) }
    var confirm by remember { mutableStateOf<Int?>(null) }
    val savedMsg = stringResource(R.string.cal_saved)
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.cal_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.cal_activity_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipRow(ActivityLevel.entries.map { it.label }, choice.activity.ordinal, { vm.setCalorieChoice(choice.copy(activity = ActivityLevel.entries[it])) })
            Text(stringResource(R.string.cal_goal_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipRow(CalorieGoalMode.entries.map { it.label }, choice.goal.ordinal, { vm.setCalorieChoice(choice.copy(goal = CalorieGoalMode.entries[it])) })
            when (val r = result) {
                is CalorieResult.Ok -> {
                    Text(CalorieNeedsLogic.summary(r.needs), style = MaterialTheme.typography.titleSmall, color = GymTheme.colors.accent)
                    SecondaryButton(stringResource(R.string.cal_save), onClick = { confirm = r.needs.target }, modifier = Modifier.fillMaxWidth())
                }
                is CalorieResult.Missing -> {
                    Text(stringResource(R.string.cal_missing, r.fields.joinToString(", ")), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    SecondaryButton(stringResource(R.string.cal_open_settings), onClick = onOpenSettings, modifier = Modifier.fillMaxWidth())
                }
            }
            Text(stringResource(R.string.cal_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    confirm?.let { kcal ->
        ConfirmDialog(
            title = stringResource(R.string.cal_confirm_title),
            text = stringResource(R.string.cal_confirm_text, kcal),
            confirmLabel = stringResource(R.string.cal_save),
            destructive = false,
            onConfirm = { confirm = null; if (vm.setCalorieGoal(kcal)) vm.notify(savedMsg) },
            onDismiss = { confirm = null },
        )
    }
}
