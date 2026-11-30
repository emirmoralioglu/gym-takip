package com.emir.gym.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.emir.gym.R
import com.emir.gym.rest.NotifStep
import com.emir.gym.rest.RestAlarmLogic
import com.emir.gym.rest.RestNotifier
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.theme.GymTheme

/** Bildirim durumu ve eylemleri: izin iste / ayar sayfasini ac. Ekrana donuste durum tazelenir. */
class NotifAccess(val enabled: Boolean, val askPermission: () -> Unit, val openSettings: () -> Unit, val enableAction: () -> Unit)

@Composable
fun rememberNotifAccess(): NotifAccess {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(RestNotifier.canNotify(ctx)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) enabled = RestNotifier.canNotify(ctx) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        enabled = RestNotifier.canNotify(ctx)
    }
    val openSettings = {
        try { ctx.startActivity(RestNotifier.settingsIntent(ctx)) } catch (_: ActivityNotFoundException) { }
    }
    val ask = {
        if (Build.VERSION.SDK_INT >= 33) {
            RestNotifier.markAsked(ctx)
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    return NotifAccess(
        enabled = enabled,
        askPermission = ask,
        openSettings = openSettings,
        // Ayarlar dugmesi: ilk seferde izin diyalogu, sonra (reddedildiyse) ayar sayfasi.
        enableAction = {
            when (RestAlarmLogic.notifStep(Build.VERSION.SDK_INT, enabled, RestNotifier.wasAsked(ctx))) {
                NotifStep.ASK -> ask()
                NotifStep.OPEN_SETTINGS -> openSettings()
                NotifStep.NOTHING -> Unit
            }
        },
    )
}

/** Sayac kartinin altindaki tek satir ipucu + ayar dugmesi (bildirim kapaliyken). */
@Composable
fun NotifHint(access: NotifAccess, modifier: Modifier = Modifier) {
    AppCard(modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 0.dp)) {
        Text(stringResource(R.string.fix_notif_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
        TextButton(onClick = access.openSettings) {
            Text(stringResource(R.string.fix_notif_open_settings), color = GymTheme.colors.accent)
        }
    }
}

/** Ayarlar > Bildirimler satiri: durum, ac dugmesi, pil notu. */
@Composable
fun NotificationSettingsCard() {
    val access = rememberNotifAccess()
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.fix_notif_row_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(
            stringResource(if (access.enabled) R.string.fix_notif_on else R.string.fix_notif_off),
            style = MaterialTheme.typography.bodyMedium,
            color = if (access.enabled) GymTheme.colors.accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(4.dp))
            if (!access.enabled) {
                SecondaryButton(stringResource(R.string.fix_notif_enable), onClick = access.enableAction, modifier = Modifier.fillMaxWidth())
            } else {
                SecondaryButton(stringResource(R.string.fix_notif_open_settings), onClick = access.openSettings, modifier = Modifier.fillMaxWidth())
            }
            Text(stringResource(R.string.fix_notif_battery), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

