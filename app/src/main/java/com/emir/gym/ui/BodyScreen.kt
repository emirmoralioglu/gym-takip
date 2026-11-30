package com.emir.gym.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.data.BmiCategory
import com.emir.gym.data.BodyLogic
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.NutritionLogic
import com.emir.gym.data.Sex
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.ChipRow
import com.emir.gym.ui.components.EmptyState
import com.emir.gym.ui.components.GymIcons
import com.emir.gym.ui.components.LineChartCard
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.components.SectionHeader
import com.emir.gym.ui.components.UiFormat
import com.emir.gym.ui.theme.GymTheme
import com.emir.gym.ui.theme.NumberStyles
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Ilerleme > Vucut: kilo, VKI, yag orani tahmini, olcu formu ve gecmisi. */
@Composable
fun BodySection(vm: GymViewModel) {
    val goals by vm.goals.collectAsState()
    val weights by vm.bodyWeights.collectAsState()
    val profile by vm.profile.collectAsState()
    val measurements by vm.measurements.collectAsState()

    val series = remember(weights) { NutritionLogic.weightSeries(weights) }
    val weight = BodyLogic.weightKg(weights, goals.bodyWeightKg)
    val bmi = BodyLogic.bmi(weight, profile.heightCm)
    val latest = measurements.maxByOrNull { it.epochDay }
    val navy = latest?.let { BodyLogic.navyBodyFat(profile.sex, profile.heightCm, it.waistCm, it.neckCm, it.hipCm) }
    val deurenberg = BodyLogic.deurenbergBodyFat(weight, profile.heightCm, profile.age, profile.sex)
    val fatSeries = remember(measurements, profile) {
        measurements.sortedBy { it.epochDay }.mapNotNull { m ->
            BodyLogic.navyBodyFat(profile.sex, profile.heightCm, m.waistCm, m.neckCm, m.hipCm)?.let { m.epochDay to it }
        }
    }

    WeightCard(series, weight)
    BmiCard(bmi, weight != null, profile)
    FatCard(profile, latest, navy, deurenberg, weight != null)
    FatChart(fatSeries)
    MeasureForm(vm, profile)
    MeasureHistory(vm, measurements)
}

@Composable
private fun WeightCard(series: List<com.emir.gym.data.BodyWeight>, weight: Double?) {
    if (series.isNotEmpty()) {
        val first = series.first()
        val last = series.last()
        LineChartCard(
            title = stringResource(R.string.body_weight_title),
            points = series.map { it.kg.toFloat() },
            trailing = stringResource(R.string.body_weight_last, UiFormat.number(last.kg)),
            startLabel = LocalDate.ofEpochDay(first.epochDay).format(DateFmt),
            endLabel = if (series.size > 1) LocalDate.ofEpochDay(last.epochDay).format(DateFmt) else null,
        )
    } else {
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.body_weight_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(6.dp))
            if (weight != null) {
                Text(stringResource(R.string.screens_kg_value, UiFormat.number(weight)), style = NumberStyles.medium, color = GymTheme.colors.accent)
            } else {
                Text(stringResource(R.string.body_weight_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BmiCard(bmi: Double?, hasWeight: Boolean, profile: BodyProfile) {
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.body_bmi_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        if (bmi != null) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(UiFormat.number(bmi, 1), style = NumberStyles.medium, color = GymTheme.colors.accent)
                Text(
                    stringResource(
                        when (BodyLogic.category(bmi)) {
                            BmiCategory.LOW -> R.string.body_bmi_low
                            BmiCategory.NORMAL -> R.string.body_bmi_normal
                            BmiCategory.OVER -> R.string.body_bmi_over
                            BmiCategory.OBESE -> R.string.body_bmi_obese
                        }
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(stringResource(R.string.body_bmi_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val need = if (!BodyLogic.validHeight(profile.heightCm)) R.string.body_bmi_need_profile else if (!hasWeight) R.string.body_bmi_need_weight else R.string.body_bmi_need_profile
            Text(stringResource(need), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FatCard(profile: BodyProfile, latest: BodyMeasurement?, navy: Double?, deurenberg: Double?, hasWeight: Boolean) {
    val failed = stringResource(R.string.body_fat_failed)
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.body_fat_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        FatRow(stringResource(R.string.body_fat_navy), navy?.let { stringResource(R.string.body_fat_value, UiFormat.number(it, 1)) } ?: failed, navy != null)
        Spacer(Modifier.height(6.dp))
        FatRow(stringResource(R.string.body_fat_deurenberg), deurenberg?.let { stringResource(R.string.body_fat_value, UiFormat.number(it, 1)) } ?: failed, deurenberg != null)
        Spacer(Modifier.height(8.dp))
        val profileMissing = !BodyLogic.validHeight(profile.heightCm) || profile.sex == null || !BodyLogic.validAge(profile.age)
        val hint = when {
            profileMissing -> R.string.body_fat_need_profile
            latest == null -> R.string.body_fat_need_measure
            navy == null && profile.sex == Sex.FEMALE && latest.hipCm == null -> R.string.body_fat_need_hip
            else -> null
        }
        if (hint != null) {
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
        if (!hasWeight && deurenberg == null && !profileMissing) {
            Text(stringResource(R.string.body_bmi_need_weight), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.body_fat_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FatRow(label: String, value: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(
            value,
            style = if (ok) NumberStyles.small else MaterialTheme.typography.bodyMedium,
            color = if (ok) GymTheme.colors.accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FatChart(series: List<Pair<Long, Double>>) {
    if (series.size < 2) {
        EmptyState(
            title = stringResource(R.string.body_fat_chart_empty_title),
            message = stringResource(R.string.body_fat_chart_empty_msg),
            icon = GymIcons.Trend,
        )
        return
    }
    LineChartCard(
        title = stringResource(R.string.body_fat_chart),
        points = series.map { it.second.toFloat() },
        trailing = stringResource(R.string.body_fat_value, UiFormat.number(series.last().second, 1)),
        startLabel = LocalDate.ofEpochDay(series.first().first).format(DateFmt),
        endLabel = LocalDate.ofEpochDay(series.last().first).format(DateFmt),
    )
}

@Composable
private fun MeasureForm(vm: GymViewModel, profile: BodyProfile) {
    val today = LocalDate.now()
    var day by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var waist by rememberSaveable { mutableStateOf("") }
    var neck by rememberSaveable { mutableStateOf("") }
    var hip by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var pickDate by remember { mutableStateOf(false) }
    val female = profile.sex == Sex.FEMALE
    val showHip = profile.sex != Sex.MALE
    val waistErr = stringResource(R.string.body_waist_invalid)
    val neckErr = stringResource(R.string.body_neck_invalid)
    val hipErr = stringResource(R.string.body_hip_invalid)
    val saved = stringResource(R.string.body_measure_saved)

    SectionHeader(stringResource(R.string.body_measure_title))
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.body_measure_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                stringResource(R.string.body_date_field) + ": " + LocalDate.ofEpochDay(day).format(DateFmt),
                onClick = { pickDate = true },
                modifier = Modifier.fillMaxWidth(),
            )
            GymField(waist, { waist = BodyLogic.sanitizeCm(it); error = null }, stringResource(R.string.body_waist_field), keyboardType = KeyboardType.Decimal, suffix = stringResource(R.string.body_unit_cm))
            GymField(neck, { neck = BodyLogic.sanitizeCm(it); error = null }, stringResource(R.string.body_neck_field), keyboardType = KeyboardType.Decimal, suffix = stringResource(R.string.body_unit_cm))
            if (showHip) {
                GymField(
                    hip, { hip = BodyLogic.sanitizeCm(it); error = null },
                    stringResource(if (female) R.string.body_hip_field else R.string.body_hip_field_optional),
                    keyboardType = KeyboardType.Decimal, suffix = stringResource(R.string.body_unit_cm),
                )
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            PrimaryButton(
                stringResource(R.string.body_measure_add),
                onClick = {
                    val w = BodyLogic.parseCm(waist)
                    val n = BodyLogic.parseCm(neck)
                    val h = if (showHip) BodyLogic.parseCm(hip) else null
                    when {
                        w == null || w !in BodyLogic.WAIST -> error = waistErr
                        n == null || n !in BodyLogic.NECK -> error = neckErr
                        (female && h == null) || (h != null && h !in BodyLogic.HIP) -> error = hipErr
                        else -> {
                            vm.saveMeasurement(BodyMeasurement(day, w, n, h))
                            vm.notify(saved)
                            waist = ""; neck = ""; hip = ""; error = null
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (pickDate) DatePickerBody(day, today.toEpochDay(), onPick = { day = it; pickDate = false }, onDismiss = { pickDate = false })
}

@Composable
private fun MeasureHistory(vm: GymViewModel, measurements: List<BodyMeasurement>) {
    if (measurements.isEmpty()) return
    var deleting by remember { mutableStateOf<BodyMeasurement?>(null) }
    val unit = stringResource(R.string.body_unit_cm)
    SectionHeader(stringResource(R.string.body_history_title))
    AppCard(Modifier.fillMaxWidth()) {
        measurements.sortedByDescending { it.epochDay }.take(15).forEach { m ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(LocalDate.ofEpochDay(m.epochDay).format(DateFmt), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    fun cm(v: Double?) = v?.let { UiFormat.number(it, 1) + " " + unit } ?: "-"
                    val rowFmt = stringResource(R.string.body_history_row, cm(m.waistCm), cm(m.neckCm))
                    val hipFmt = m.hipCm?.let { stringResource(R.string.body_history_hip, cm(it)) } ?: ""
                    val line = rowFmt + hipFmt
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { deleting = m }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.screens_delete))
                }
            }
        }
    }
    deleting?.let { m ->
        ConfirmDialog(
            title = stringResource(R.string.body_delete_title),
            text = stringResource(R.string.body_delete_text, LocalDate.ofEpochDay(m.epochDay).format(DateFmt)),
            confirmLabel = stringResource(R.string.screens_delete),
            onConfirm = { deleting = null; vm.deleteMeasurement(m) },
            onDismiss = { deleting = null },
        )
    }
}

/** Turkce gorunumlu tarih secici; bugunden sonrasi secilemez. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerBody(epochDay: Long, todayDay: Long, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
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

/** Ayarlar > Profil: boy, yas, cinsiyet. Bos birakilabilir. */
@Composable
fun ProfileCard(vm: GymViewModel, saved: BodyProfile) {
    var height by remember(saved) { mutableStateOf(saved.heightCm?.let { UiFormat.number(it, 1) } ?: "") }
    var age by remember(saved) { mutableStateOf(saved.age?.toString() ?: "") }
    var sex by remember(saved) { mutableStateOf(saved.sex) }
    val heightErr = stringResource(R.string.body_height_invalid)
    val ageErr = stringResource(R.string.body_age_invalid)
    val savedMsg = stringResource(R.string.screens_saved)
    val labels = listOf(stringResource(R.string.body_sex_male), stringResource(R.string.body_sex_female))
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.body_profile_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(stringResource(R.string.body_profile_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GymField(height, { height = BodyLogic.sanitizeCm(it) }, stringResource(R.string.body_height_field), keyboardType = KeyboardType.Decimal, suffix = stringResource(R.string.body_unit_cm))
            GymField(age, { age = it.filter(Char::isDigit).take(3) }, stringResource(R.string.body_age_field), keyboardType = KeyboardType.Number, suffix = stringResource(R.string.body_unit_years))
            Text(stringResource(R.string.body_sex_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipRow(labels, selectedIndex = sex?.ordinal ?: -1, onSelect = { i ->
                val picked = Sex.entries[i]
                sex = if (sex == picked) null else picked
            })
            SecondaryButton(
                stringResource(R.string.screens_save),
                onClick = {
                    val h = if (height.isBlank()) null else BodyLogic.parseCm(height)
                    val a = if (age.isBlank()) null else age.toIntOrNull()
                    when {
                        height.isNotBlank() && !BodyLogic.validHeight(h) -> vm.notify(heightErr)
                        age.isNotBlank() && !BodyLogic.validAge(a) -> vm.notify(ageErr)
                        vm.setProfile(BodyProfile(h, a, sex)) -> vm.notify(savedMsg)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
