package com.emir.gym

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.content.Intent
import com.emir.gym.reminder.ReminderNotifier
import com.emir.gym.ui.WeeklyReportScreen
import com.emir.gym.rest.AppForeground
import com.emir.gym.rest.RestAlarmLogic
import com.emir.gym.rest.RestNotifier
import com.emir.gym.ui.AssistantFab
import com.emir.gym.ui.rememberNotifAccess
import com.emir.gym.ui.AssistantScreen
import com.emir.gym.ui.AssistantSettingsScreen
import com.emir.gym.ui.DayFolderScreen
import com.emir.gym.ui.MaxContentWidth
import com.emir.gym.ui.NutritionScreen
import com.emir.gym.ui.ProgressScreen
import com.emir.gym.ui.RestPillHost
import com.emir.gym.ui.SettingsScreen
import com.emir.gym.ui.WeeklyScreen
import com.emir.gym.ui.WorkoutScreen
import com.emir.gym.ui.components.GymBottomBar
import com.emir.gym.ui.components.GymIcons
import com.emir.gym.ui.components.GymNavItem
import com.emir.gym.ui.components.UiFormat
import com.emir.gym.ui.theme.GymTheme

private const val SETTINGS_TAB = 4

class MainActivity : ComponentActivity() {
    private val vm: GymViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RestNotifier.ensureChannel(this)
        // Hatirlatma bildiriminden acildiysa hedef sekme/ekran (yeniden olusturmada tekrar islenmez).
        if (savedInstanceState == null) vm.pendingNav.value = intent?.getStringExtra(ReminderNotifier.EXTRA_NAV)?.takeIf { it.isNotEmpty() }
        setContent { GymTheme { GymApp(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(ReminderNotifier.EXTRA_NAV)?.takeIf { it.isNotEmpty() }?.let { vm.pendingNav.value = it }
    }

    override fun onStart() {
        super.onStart()
        AppForeground.visible = true
        // Widget, uygulama on plana gelince taze veriyi gostersin.
        com.emir.gym.widget.WidgetUpdater.requestUpdate(this)
        // Uygulama acilinca eski "Dinlenme bitti" bildirimi kalmasin.
        RestNotifier.cancelNotification(this)
    }

    override fun onStop() {
        AppForeground.visible = false
        super.onStop()
    }
}

@Composable
private fun GymApp(vm: GymViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Açık gün klasörünün hafta günü (1..7); null = Antrenman ana ekranı.
    var folder by rememberSaveable { mutableStateOf<Int?>(null) }
    // Antrenman sekmesinde acik "Plan sablonlari" ekrani (Scaffold icinde; snackbar gorunur kalir).
    var templates by rememberSaveable { mutableStateOf(false) }
    // Antrenman ana ekranindaki "Gecmis antrenmanlar" kisayolu: Ilerleme > Gecmis > Takvim.
    var openCalendar by remember { mutableStateOf(false) }
    // Asistan katmanlari (yigin): "", "chat", "settings", "chat,settings". Geri tusu en ustteki katmani kapatir.
    var overlay by rememberSaveable { mutableStateOf("") }
    val layers = overlay.split(',').filter { it.isNotEmpty() }
    fun push(layer: String) { overlay = (layers + layer).joinToString(",") }
    fun pop() { overlay = layers.dropLast(1).joinToString(",") }
    // Ilk sayac baslayinca (set isaretlenince) bildirim izni bir kez istenir; reddedilirse sayac yine calisir.
    val notif = rememberNotifAccess()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val starts by vm.restStarts.collectAsState()
    LaunchedEffect(starts) {
        if (starts > 0 && RestAlarmLogic.shouldAskOnTimerStart(android.os.Build.VERSION.SDK_INT, notif.enabled, RestNotifier.wasAsked(ctx))) {
            notif.askPermission()
        }
    }
    // Hatirlatma bildirimine dokunma: su -> Beslenme sekmesi, haftalik -> rapor ekrani.
    val nav by vm.pendingNav.collectAsState()
    LaunchedEffect(nav) {
        when (nav) {
            ReminderNotifier.NAV_NUTRITION -> { overlay = ""; folder = null; tab = 3 }
            ReminderNotifier.NAV_REPORT -> { overlay = "report"; folder = null }
            ReminderNotifier.NAV_WORKOUT -> { overlay = ""; folder = null; templates = false; tab = 0 }
            // Widget: bugunun gun klasoru ("day:5"); gecersizse ana ekran.
            else -> nav?.takeIf { it.startsWith(ReminderNotifier.NAV_DAY_PREFIX) }?.let { n ->
                overlay = ""; tab = 0; templates = false
                folder = n.removePrefix(ReminderNotifier.NAV_DAY_PREFIX).toIntOrNull()?.takeIf { it in 1..7 }
            }
        }
        if (nav != null) vm.clearNav()
    }
    val snackbar = remember { SnackbarHostState() }
    val error by vm.error.collectAsState()
    val record by vm.newRecord.collectAsState()
    LaunchedEffect(error) {
        error?.let { snackbar.showSnackbar(it); vm.clearError() }
    }
    val items = listOf(
        GymNavItem(stringResource(R.string.screens_tab_workout), GymIcons.Today),
        GymNavItem(stringResource(R.string.tab_weekly), GymIcons.Week),
        GymNavItem(stringResource(R.string.tab_progress), GymIcons.Trend),
        GymNavItem(stringResource(R.string.tab_nutrition), GymIcons.Meal),
        GymNavItem(stringResource(R.string.tab_settings), GymIcons.Sliders),
    )
    when (layers.lastOrNull()) {
        "chat" -> {
            AssistantScreen(
                vm,
                onClose = { pop() },
                onOpenSettings = { push("settings") },
                onGoTab = { t -> overlay = ""; folder = null; tab = t },
            )
            return
        }
        "settings" -> {
            AssistantSettingsScreen(vm, onBack = { pop() })
            return
        }
        "mealplan" -> {
            com.emir.gym.ui.MealPlanScreen(
                vm, onBack = { pop() },
                onOpenAssistantSettings = { push("settings") },
                onOpenGoals = { overlay = ""; folder = null; tab = SETTINGS_TAB },
            )
            return
        }
        "report" -> {
            WeeklyReportScreen(vm, onBack = { pop() }, onOpenAssistantSettings = { push("settings") })
            return
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                // Sohbet dugmesi: alt cubugun ustunde, icerigi kapatmaz (cubukla birlikte yer ayirir); dinlenme sayacinin ustunde.
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), contentAlignment = Alignment.CenterEnd) {
                    AssistantFab(
                        onClick = { push("chat") },
                        // Uzun basma: sohbeti ac + mikrofonu bir kez baslat.
                        onLongClick = { vm.assistantUi.voice.request(); push("chat") },
                    )
                }
                RestPillHost(vm)
                GymBottomBar(
                    items = items,
                    selectedIndex = tab,
                    onSelect = {
                        // Seçili Antrenman sekmesine tekrar dokunmak klasörden ana ekrana döner.
                        if (it == 0 && tab == 0) { folder = null; templates = false }
                        tab = it
                    },
                )
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        when (tab) {
            0 -> {
                val f = folder
                if (templates) com.emir.gym.ui.PlanTemplatesScreen(vm, onBack = { templates = false }, modifier = m)
                else if (f == null) WorkoutScreen(vm, onOpenDay = { folder = it }, modifier = m, onOpenHistory = { openCalendar = true; tab = 2 }, onOpenTemplates = { templates = true })
                else DayFolderScreen(vm, f, onBack = { folder = null }, modifier = m, onOpenTemplates = { templates = true })
            }
            1 -> WeeklyScreen(vm, m, onOpenReport = { push("report") })
            2 -> ProgressScreen(vm, m, openCalendar = openCalendar, onCalendarOpened = { openCalendar = false })
            3 -> NutritionScreen(vm, onOpenSettings = { tab = SETTINGS_TAB }, modifier = m, onOpenMealPlan = { push("mealplan") })
            else -> SettingsScreen(vm, m, onOpenAssistantSettings = { push("settings") })
        }
    }
    record?.let { r ->
        AlertDialog(
            onDismissRequest = vm::clearNewRecord,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { Icon(GymIcons.Trophy, null, tint = GymTheme.colors.pr) },
            title = { Text(stringResource(R.string.record_title)) },
            text = {
                Column {
                    Text(r.exercise, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    if (r.weightBroken) Text(stringResource(R.string.record_weight, UiFormat.number(r.weightKg), UiFormat.number(r.prevWeightKg)))
                    if (r.oneRmBroken) Text(stringResource(R.string.record_1rm, UiFormat.number(r.oneRm, 1), UiFormat.number(r.prevOneRm, 1)))
                }
            },
            confirmButton = { TextButton(onClick = vm::clearNewRecord) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}
