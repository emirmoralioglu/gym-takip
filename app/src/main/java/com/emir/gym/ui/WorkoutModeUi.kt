package com.emir.gym.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.GymIcons
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.theme.GymTheme
import com.emir.gym.workout.WorkoutSession

/**
 * Antrenman modu dugmesi: kapaliyken 'Antrenmani baslat' (bildirim izni yoksa mevcut izin akisi), aciksa
 * kisa ipucu ve 'Antrenmani bitir'. Yalnizca agirlik gunu icin cagrilir.
 */
@Composable
fun WorkoutModeButton(vm: GymViewModel, weekday: Int, modifier: Modifier = Modifier, onStarted: () -> Unit = {}, secondary: Boolean = false) {
    val ctx = LocalContext.current
    remember { WorkoutSession(ctx) } // activeFlow ilk degerini alsin
    val active by WorkoutSession.activeFlow.collectAsState()
    val access = rememberNotifAccess()
    // Izin sonradan verilirse bildirim hemen gorunsun.
    LaunchedEffect(access.enabled, active) { if (active == true && access.enabled) vm.refreshWorkout() }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (active == true) {
            Text(stringResource(R.string.workout_active_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(stringResource(R.string.workout_finish), onClick = { vm.finishWorkout() }, modifier = Modifier.fillMaxWidth())
        } else {
            val start = {
                vm.startWorkout(weekday)
                if (!access.enabled) access.enableAction()
                onStarted()
            }
            if (secondary) SecondaryButton(stringResource(R.string.workout_start), onClick = start, modifier = Modifier.fillMaxWidth(), icon = GymIcons.Play)
            else PrimaryButton(stringResource(R.string.workout_start), onClick = start, modifier = Modifier.fillMaxWidth(), icon = GymIcons.Play)
        }
    }
}

/** Ayarlar > Bildirimler: kilit ekraninda hareket adi ve kontrol gorunsun mu (varsayilan acik). */
@Composable
fun WorkoutLockSettingCard(vm: GymViewModel) {
    val ctx = LocalContext.current
    val session = remember { WorkoutSession(ctx) }
    var on by remember { mutableStateOf(session.showOnLock) }
    val c = GymTheme.colors
    AppCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Switch) { v ->
                on = v; session.showOnLock = v; vm.refreshWorkout()
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.workout_lock_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.workout_lock_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = on, onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = c.accentFill, checkedThumbColor = c.onAccentFill),
            )
        }
    }
}
