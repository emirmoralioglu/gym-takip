package com.emir.gym.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.data.BuiltInTemplates
import com.emir.gym.data.DecodeResult
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanTemplate
import com.emir.gym.data.PlanTemplateCodec
import com.emir.gym.data.PlanTemplateLogic
import com.emir.gym.data.TemplateData
import com.emir.gym.data.TemplateNameError
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.EmptyState
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.components.SectionHeader
import com.emir.gym.ui.theme.GymTheme
import com.emir.gym.ui.theme.LabelStyles
import com.emir.gym.ui.theme.upperTr
import com.emir.gym.workout.WorkoutSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SavedFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

/** Listede ve onizlemede gosterilen sablon (hazir ya da kullanici). data null = okunamayan kullanici sablonu. */
private data class TplItem(
    val key: String,
    val name: String,
    val description: String,
    val data: TemplateData?,
    val user: PlanTemplate?,
)

@Composable
private fun nameErrorText(e: TemplateNameError): String = when (e) {
    TemplateNameError.EMPTY -> stringResource(R.string.tpl_err_name_empty)
    TemplateNameError.TOO_LONG -> stringResource(R.string.tpl_err_name_long, PlanTemplateLogic.MAX_NAME)
    TemplateNameError.RESERVED -> stringResource(R.string.tpl_err_name_reserved)
    TemplateNameError.TAKEN -> stringResource(R.string.tpl_err_name_taken)
}

@Composable
private fun TemplateStats(data: TemplateData?) {
    Text(
        if (data == null) stringResource(R.string.tpl_broken)
        else stringResource(R.string.tpl_stats, data.weightDays, data.swimDays, data.exerciseCount),
        style = MaterialTheme.typography.labelLarge,
        color = GymTheme.colors.accent,
    )
}

/** Plan şablonları: hazır programlar, kendi şablonların, önizleme ve uygulama. */
@Composable
fun PlanTemplatesScreen(vm: GymViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    // Oturum bayragini (activeFlow) baslatir; ekran acikken oturum degisimini izler.
    remember { WorkoutSession(ctx) }
    val sessionActive by WorkoutSession.activeFlow.collectAsState()
    val userTemplates by vm.planTemplates.collectAsState()
    val busy by vm.templateBusy.collectAsState()

    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showSave by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PlanTemplate?>(null) }
    var deleting by remember { mutableStateOf<PlanTemplate?>(null) }
    var confirmApply by remember { mutableStateOf(false) }

    val builtIns = BuiltInTemplates.all.map { TplItem("b:${it.id}", it.name, it.description, it.data, null) }
    val users = userTemplates.orEmpty().map { t ->
        val data = (PlanTemplateCodec.decode(t.json) as? DecodeResult.Ok)?.data
        val saved = stringResource(R.string.tpl_saved_at, SavedFmt.format(Instant.ofEpochMilli(t.createdAt).atZone(ZoneId.systemDefault())))
        TplItem("u:${t.id}", t.name, saved, data, t)
    }
    val selected = (builtIns + users).firstOrNull { it.key == selectedKey }

    BackHandler { if (selected != null) selectedKey = null else onBack() }

    ScreenColumn(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (selected != null) selectedKey = null else onBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.screens_back))
            }
            Spacer(Modifier.width(4.dp))
            Text(
                if (selected != null) selected.name else stringResource(R.string.tpl_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }

        if (selected != null) {
            TemplatePreview(
                item = selected,
                canApply = !busy && sessionActive != true,
                sessionActive = sessionActive == true,
                onApply = { confirmApply = true },
            )
        } else {
            Text(stringResource(R.string.tpl_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionHeader(stringResource(R.string.tpl_section_builtin))
            builtIns.forEach { item -> TemplateCard(item, onOpen = { selectedKey = item.key }, onRename = {}, onDelete = {}) }

            SectionHeader(stringResource(R.string.tpl_section_user))
            when {
                userTemplates == null -> Text(stringResource(R.string.screens_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                users.isEmpty() -> AppCard(Modifier.fillMaxWidth()) {
                    EmptyState(
                        title = stringResource(R.string.tpl_user_empty_title),
                        message = stringResource(R.string.tpl_user_empty_message),
                        modifier = Modifier.padding(0.dp),
                    )
                }
                else -> users.forEach { item ->
                    TemplateCard(item, onOpen = { selectedKey = item.key }, onRename = { renaming = item.user }, onDelete = { deleting = item.user })
                }
            }
            Text(
                stringResource(R.string.tpl_backup_hint, PlanTemplateLogic.MAX_BACKUPS),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SecondaryButton(stringResource(R.string.tpl_save_current), onClick = { showSave = true }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        }
    }

    if (confirmApply && selected?.data != null) {
        val data = selected.data
        ConfirmDialog(
            title = stringResource(R.string.tpl_apply_title),
            text = stringResource(R.string.tpl_apply_text),
            confirmLabel = stringResource(R.string.tpl_apply),
            onConfirm = {
                confirmApply = false
                vm.applyTemplate(data) { ok -> if (ok) selectedKey = null }
            },
            onDismiss = { confirmApply = false },
            destructive = false,
        )
    }
    if (showSave) {
        NameDialog(
            title = stringResource(R.string.tpl_save_title),
            initial = "",
            existing = userTemplates.orEmpty(),
            selfId = null,
            confirmLabel = stringResource(R.string.tpl_save),
            onConfirm = { name -> vm.saveCurrentPlanAsTemplate(name) { ok -> if (ok) showSave = false } },
            onDismiss = { showSave = false },
        )
    }
    renaming?.let { t ->
        NameDialog(
            title = stringResource(R.string.tpl_rename_title),
            initial = if (PlanTemplateLogic.isBackup(t.name)) "" else t.name,
            existing = userTemplates.orEmpty(),
            selfId = t.id,
            confirmLabel = stringResource(R.string.tpl_save),
            onConfirm = { name -> vm.renameTemplate(t.id, name) { ok -> if (ok) renaming = null } },
            onDismiss = { renaming = null },
        )
    }
    deleting?.let { t ->
        ConfirmDialog(
            title = stringResource(R.string.tpl_delete_title),
            text = stringResource(R.string.tpl_delete_text, t.name),
            confirmLabel = stringResource(R.string.tpl_delete),
            onConfirm = { deleting = null; if (selectedKey == "u:${t.id}") selectedKey = null; vm.deleteTemplate(t.id) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun TemplateCard(item: TplItem, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    AppCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Text(item.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(2.dp))
        Text(item.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        TemplateStats(item.data)
        if (item.user != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onRename) { Text(stringResource(R.string.tpl_rename)) }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.tpl_delete), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun TemplatePreview(item: TplItem, canApply: Boolean, sessionActive: Boolean, onApply: () -> Unit) {
    Text(item.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TemplateStats(item.data)
    val data = item.data
    if (data == null) {
        Text(stringResource(R.string.tpl_broken), color = MaterialTheme.colorScheme.error)
        return
    }
    Text(stringResource(R.string.tpl_preview_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    data.days.sortedBy { it.weekday }.forEach { d ->
        AppCard(Modifier.fillMaxWidth()) {
            val type = stringResource(
                when (d.type) {
                    PlanDayType.AGIRLIK -> R.string.tpl_type_weight
                    PlanDayType.YUZME -> R.string.tpl_type_swim
                    PlanDayType.DINLENME -> R.string.tpl_type_rest
                },
            )
            Text(weekdayName(d.weekday).upperTr(), style = LabelStyles.caps, color = GymTheme.colors.accent)
            Spacer(Modifier.height(2.dp))
            Text(
                if (d.title.trim().equals(type, ignoreCase = true)) d.title else stringResource(R.string.tpl_day_line, d.title, type),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (d.exercises.isEmpty() && d.note.isNotBlank()) {
                Text(d.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (d.exercises.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    d.exercises.forEach { e ->
                        Text(
                            stringResource(R.string.tpl_ex_line, ExerciseCatalog.displayName(e.name), e.sets, e.reps, e.restSec),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
    if (sessionActive) {
        Text(stringResource(R.string.tpl_session_active), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
    PrimaryButton(stringResource(R.string.tpl_apply), onClick = onApply, modifier = Modifier.fillMaxWidth(), enabled = canApply)
}

/** Ad girişi: boş, uzun, ayrılmış ve aynı ad hataları yazarken satır içinde gösterilir. */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    existing: List<PlanTemplate>,
    selfId: Long?,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    var touched by remember { mutableStateOf(false) }
    val error = PlanTemplateLogic.checkName(text, existing, selfId)
    val shown = if (error != null && (touched || text.isNotEmpty())) error else null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GymField(text, { text = it; touched = true }, stringResource(R.string.tpl_name_label), isError = shown != null)
                if (shown != null) Text(nameErrorText(shown), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = error == null, onClick = { onConfirm(text.trim()) }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
