package com.emir.gym.ui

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
import com.emir.gym.R
import com.emir.gym.reminder.WaterTracker
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.theme.GymTheme

/** Ayarlar > Bildirimler: kalici su takibi bildirimi anahtari (varsayilan kapali). */
@Composable
fun WaterTrackerSettingCard() {
    val ctx = LocalContext.current
    val access = rememberNotifAccess()
    var on by remember { mutableStateOf(WaterTracker.isEnabled(ctx)) }
    val c = GymTheme.colors
    AppCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Switch) { v ->
                on = v
                WaterTracker.setEnabled(ctx, v)
                // Bildirim izni yoksa mevcut izin akisi.
                if (v && !access.enabled) access.enableAction()
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.wt_setting_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.wt_setting_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = on, onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = c.accentFill, checkedThumbColor = c.onAccentFill),
            )
        }
    }
}
