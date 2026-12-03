package com.emir.gym.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.assistant.AssistantError
import com.emir.gym.assistant.OneShotResult
import com.emir.gym.data.MealPlan
import com.emir.gym.data.MealPlanCodec
import com.emir.gym.data.MealPlanPrompt
import com.emir.gym.data.MealPlanStore
import com.emir.gym.data.PlanParse
import com.emir.gym.data.PlanStorage
import com.emir.gym.data.ShopItem
import com.emir.gym.data.ShoppingList
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.components.SectionHeader
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** SharedPreferences destekli plan deposu (Room semasi degismez). */
class PrefsPlanStorage(ctx: Context) : PlanStorage {
    private val p = ctx.applicationContext.getSharedPreferences("meal_plan", Context.MODE_PRIVATE)
    override fun get(key: String): String? = p.getString(key, null)
    override fun put(key: String, value: String?) { p.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
}

/** Beslenme sekmesindeki giris karti. */
@Composable
fun MealPlanEntryCard(onOpen: () -> Unit) {
    AppCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Text(stringResource(R.string.mp_open_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(stringResource(R.string.mp_open_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun MealPlanScreen(vm: GymViewModel, onBack: () -> Unit, onOpenAssistantSettings: () -> Unit, onOpenGoals: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val store = remember { MealPlanStore(PrefsPlanStorage(ctx)) }
    var plan by remember { mutableStateOf<MealPlan?>(store.plan()) }
    val items = remember(plan) { plan?.let { ShoppingList.merge(it) }.orEmpty() }
    var checked by remember(items) { mutableStateOf(store.checked(items)) }
    var prefs by remember { mutableStateOf(store.prefs()) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<AssistantError?>(null) }
    var parseErr by remember { mutableStateOf(false) }
    var remaining by remember { mutableStateOf<Int?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val goals by vm.goals.collectAsState()
    val weights by vm.bodyWeights.collectAsState()
    val kcal = goals.calories
    val proteinG = remember(goals, weights) {
        goals.withEffectiveWeight(weights, LocalDate.now().toEpochDay()).proteinRange()?.let { ((it.start + it.endInclusive) / 2).roundToInt() }
    }
    val days = stringArrayResource(R.array.mp_days)

    fun generate() {
        loading = true; err = null; parseErr = false
        val prompt = MealPlanPrompt.user(kcal, proteinG, prefs)
        scope.launch {
            // Tek istek, secili saglayici; sayac OneShot icinde (sinirda istek atilmaz, baska saglayiciya gecilmez).
            val a = vm.assistant
            when (val res = a.oneShot(MealPlanPrompt.SYSTEM, prompt, MealPlanPrompt.MAX_TOKENS)) {
                is OneShotResult.Ok -> when (val p = MealPlanCodec.parse(res.text)) {
                    is PlanParse.Ok -> { store.replace(p.plan); plan = p.plan }
                    is PlanParse.Fail -> parseErr = true // eski plan ve isaretler korunur
                }
                is OneShotResult.Err -> err = res.error
            }
            remaining = a.remainingRequests()
            loading = false
        }
    }

    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹", style = MaterialTheme.typography.titleLarge) }
            Text(stringResource(R.string.mp_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(stringResource(R.string.mp_medical), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        AppCard(Modifier.fillMaxWidth()) {
            if (kcal == null) {
                Text(stringResource(R.string.mp_no_kcal), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(8.dp))
                SecondaryButton(stringResource(R.string.mp_open_settings), onClick = onOpenGoals, modifier = Modifier.fillMaxWidth())
            } else {
                Text(
                    stringResource(
                        R.string.mp_goals, kcal.toString(),
                        proteinG?.let { stringResource(R.string.mp_goal_protein, it) } ?: stringResource(R.string.mp_goal_protein_none),
                    ),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(10.dp))
            GymField(
                prefs, { prefs = it.take(MealPlanStore.MAX_PREFS); store.setPrefs(prefs) },
                stringResource(R.string.mp_prefs_title), modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp), singleLine = false,
            )
            Text(stringResource(R.string.mp_prefs_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.mp_prefs_send_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            err?.let { e ->
                Text(
                    if (e.kind == AssistantError.Kind.NO_KEY) stringResource(R.string.mp_err_no_key) else e.message,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                if (e.kind == AssistantError.Kind.NO_KEY) {
                    SecondaryButton(stringResource(R.string.mp_open_assistant), onClick = onOpenAssistantSettings, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (parseErr) {
                Text(stringResource(R.string.mp_err_parse), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }
            if (loading) Text(stringResource(R.string.mp_loading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else PrimaryButton(
                stringResource(if (plan == null) R.string.mp_create else R.string.mp_recreate),
                onClick = { if (plan == null) generate() else confirm = true },
                modifier = Modifier.fillMaxWidth(),
                enabled = kcal != null,
            )
            remaining?.let {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.mp_remaining, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val p = plan
        if (p == null) {
            Text(stringResource(R.string.mp_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            for (d in 1..7) {
                val meals = p.ofDay(d)
                if (meals.isEmpty()) continue
                SectionHeader(days.getOrElse(d - 1) { "" })
                AppCard(Modifier.fillMaxWidth()) {
                    meals.forEachIndexed { i, m ->
                        if (i > 0) Spacer(Modifier.height(8.dp))
                        Text(m.slot, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(m.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(R.string.mp_meal_line, m.kcal, m.proteinG), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.mp_day_total, meals.sumOf { it.kcal }, meals.sumOf { it.proteinG }),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            SectionHeader(stringResource(R.string.mp_shop_title))
            AppCard(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.mp_shop_progress, checked.size, items.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                items.forEach { item ->
                    ShopRow(item, item.key in checked) {
                        store.toggle(item.key, items)
                        checked = store.checked(items)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val title = stringResource(R.string.mp_shop_share_title)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(
                        stringResource(R.string.mp_shop_clear),
                        onClick = { store.clearChecked(); checked = store.checked(items) },
                        modifier = Modifier.weight(1f),
                        enabled = checked.isNotEmpty(),
                    )
                    SecondaryButton(
                        stringResource(R.string.mp_shop_share),
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, ShoppingList.shareText(title, items))
                            ctx.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (confirm) ConfirmDialog(
        title = stringResource(R.string.mp_confirm_title),
        text = stringResource(R.string.mp_confirm_text),
        confirmLabel = stringResource(R.string.mp_confirm_ok),
        destructive = false,
        onConfirm = { confirm = false; generate() },
        onDismiss = { confirm = false },
    )
}

@Composable
private fun ShopRow(item: ShopItem, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(
            item.name + if (item.amount.isEmpty()) "" else " · ${item.amount}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (checked) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
        )
    }
}
