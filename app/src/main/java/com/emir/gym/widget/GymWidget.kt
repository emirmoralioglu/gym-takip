package com.emir.gym.widget

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.emir.gym.MainActivity
import com.emir.gym.R
import com.emir.gym.assistant.AssistantContext
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.SettingsStore
import com.emir.gym.reminder.ReminderNotifier
import com.emir.gym.reminder.WaterActionReceiver
import com.emir.gym.reminder.WaterUndo
import com.emir.gym.rest.PrefsEndStore
import com.emir.gym.workout.WorkoutActions
import com.emir.gym.workout.WorkoutModeNotifier
import com.emir.gym.workout.WorkoutStarter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

private val Ink = Color(0xFFF4F4F5)
private val Muted = Color(0xFFA1A1AA)
private val Lime = Color(0xFFC6FF3D)
private val LimeInk = Color(0xFF141F00)
private val Track = Color(0xFF2A2A2F)

private val SMALL = DpSize(110.dp, 110.dp)
private val MEDIUM = DpSize(250.dp, 110.dp)

/** Ana ekran widget'i: bugunun plani, su (+250/+500) ve protein. Durum hesabi [WidgetLogic]'te. */
class GymWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val first = WidgetData.load(context)
        WidgetUpdater.scheduleNext(context, first?.restEndAtMs)
        provideContent {
            // Glance oturumu acikken provideGlance yeniden calismaz: durum, yenileme sayacindan akar.
            val state by remember {
                WidgetUpdater.ticks.drop(1).mapLatest {
                    WidgetData.load(context).also { WidgetUpdater.scheduleNext(context, it?.restEndAtMs) }
                }
            }.collectAsState(first)
            WidgetContent(state)
        }
    }
}

class GymWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GymWidget()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetUpdater.ACTION_REFRESH) {
            // Gece yarisi / sayac bitisi: dogru gunu ve sayacin kalkmasini gosterir.
            val pr = goAsync()
            CoroutineScope(Dispatchers.Default).launch {
                try { WidgetUpdater.updateNow(context.applicationContext) } finally { pr.finish() }
            }
            return
        }
        super.onReceive(context, intent)
    }

    override fun onDisabled(context: Context) {
        // Kalici su takibi aciksa gece yarisi alarmi ona da lazim.
        if (!com.emir.gym.reminder.WaterTracker.isEnabled(context)) WidgetUpdater.cancelAlarm(context)
        super.onDisabled(context)
    }
}

/** Widget verisini Room/ayarlardan bir kez okur. Okuma hatasinda null (widget bos durum gosterir). */
object WidgetData {
    suspend fun load(ctx: Context, today: LocalDate = LocalDate.now(), nowMs: Long = System.currentTimeMillis()): WidgetState? = try {
        val db = AppDatabase.get(ctx)
        val settings = SettingsStore(ctx)
        val tracking = db.trackingDao()
        val plan = db.planDao()
        WidgetLogic.compute(
            today = today,
            nowMs = nowMs,
            planDays = plan.observeDays().first(),
            planExercises = plan.observeExercises().first(),
            entries = db.workoutDao().observeAll().first(),
            activities = tracking.observeActivities().first(),
            meals = tracking.observeMeals().first(),
            water = tracking.observeWater().first(),
            weights = tracking.observeBodyWeights().first(),
            goals = settings.goals.value,
            creatine = settings.reminders.value.creatine,
            restEndAtMs = PrefsEndStore(ctx).get(),
            session = com.emir.gym.workout.WorkoutSession(ctx).load(),
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("GymWidget", "widget verisi okunamadi", e)
        null
    }
}

private val ML_KEY = ActionParameters.Key<Int>("ml")

/** '+250' / '+500': uygulamayi acmadan su kaydi ekler (bildirim eylemiyle ayni yazma yolu). */
class AddWaterAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val ml = parameters[ML_KEY] ?: return
        if (ml !in WidgetLogic.WATER_AMOUNTS) return
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        if (!WidgetClicks.accept(app, now)) return // hizli cift dokunus
        // Belirtec = dokunus zamani (benzersiz); bildirim eylemiyle ayni ActionDedup deposu.
        val ok = WaterActionReceiver.handle(app, ml, now, notify = false)
        if (!ok) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(app, app.getString(R.string.widget_water_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** '↩': bugunun en son su kaydini siler (bugun kayit yoksa hicbir sey yapmaz). */
class UndoWaterAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val app = context.applicationContext
        // Ekleme dokunusundan ayri anahtar: hizli 'ekle sonra geri al' calisir, hizli cift geri al engellenir.
        if (!WidgetClicks.accept(app, System.currentTimeMillis(), WidgetClicks.KEY_UNDO)) return
        WaterUndo.undoLastOfDay(app)
    }
}

/** Son kabul edilen su dokunusu zamani (kalici; surec olse de cift dokunus korunur). */
object WidgetClicks {
    private val lock = Any()
    const val KEY_ADD = "last"
    const val KEY_UNDO = "last_undo"
    const val KEY_WORKOUT = "last_workout"
    const val KEY_WORKOUT_END = "last_workout_end"

    fun accept(ctx: Context, nowMs: Long, key: String = KEY_ADD): Boolean = synchronized(lock) {
        val p = ctx.getSharedPreferences("widget_clicks", Context.MODE_PRIVATE)
        val last = if (p.contains(key)) p.getLong(key, 0L) else null
        if (!WidgetLogic.clickAllowed(last, nowMs)) return false
        p.edit().putLong(key, nowMs).commit()
        true
    }
}

private fun c(color: Color) = ColorProvider(color)

/** '▶ Antrenmani baslat': uygulamayi acmadan oturum + bildirim baslatir (bildirim izni yoksa uygulamayi acar). */
class StartWorkoutAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val app = context.applicationContext
        if (!WidgetClicks.accept(app, System.currentTimeMillis(), WidgetClicks.KEY_WORKOUT)) return // hizli cift dokunus
        when (WorkoutStarter.startFromWidget(app)) {
            WorkoutStarter.Result.OPEN_APP -> try {
                // Izin akisi: bugunun gun klasoru acilir (orada 'Antrenmani baslat' izni ister).
                app.startActivity(
                    Intent(app, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(ReminderNotifier.EXTRA_NAV, "${ReminderNotifier.NAV_DAY_PREFIX}${LocalDate.now().dayOfWeek.value}"),
                )
            } catch (e: Exception) {
                android.util.Log.w("GymWidget", "uygulama acilamadi", e)
            }
            WorkoutStarter.Result.ALREADY_ACTIVE, WorkoutStarter.Result.NOT_STARTABLE -> WidgetUpdater.requestUpdate(app) // durum eskiydi
            WorkoutStarter.Result.STARTED -> Unit
        }
    }
}

/** 'Bitir': mevcut oturum bitirme yolu (dinlenme sayacina dokunmaz). */
class FinishWorkoutAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val app = context.applicationContext
        if (!WidgetClicks.accept(app, System.currentTimeMillis(), WidgetClicks.KEY_WORKOUT_END)) return
        WorkoutActions.finish(app)
    }
}

@Composable
private fun WorkoutButtonView(ctx: Context, s: WidgetState, wide: Boolean) {
    val start = s.workout == WorkoutButton.Start
    // Uzun metin yalniz yeterli genislikte (sol sutun ~150dp); dar yerde kisa metin (kesilmesin).
    val roomy = wide && LocalSize.current.width >= 300.dp
    val label = ctx.getString(if (!start) R.string.widget_wk_finish else if (roomy) R.string.widget_wk_start else R.string.widget_wk_start_short)
    val cd = ctx.getString(if (start) R.string.widget_cd_wk_start else R.string.widget_cd_wk_finish)
    val action = when {
        !start -> actionRunCallback<FinishWorkoutAction>()
        // Bildirim izni yoksa dogrudan uygulamayi ac (arka plandan etkinlik baslatmaya guvenme).
        !WorkoutModeNotifier.canNotify(ctx) -> actionStartActivity(
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(ReminderNotifier.EXTRA_NAV, "${ReminderNotifier.NAV_DAY_PREFIX}${s.weekday}"),
        )
        else -> actionRunCallback<StartWorkoutAction>()
    }
    Box(
        modifier = GlanceModifier.fillMaxWidth().height(30.dp)
            .background(ImageProvider(R.drawable.widget_btn_bg))
            .clickable(action)
            .semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = c(LimeInk), fontSize = if (wide) 12.sp else 13.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun WidgetContent(state: WidgetState?) {
    val ctx = LocalContext.current
    val wide = LocalSize.current.width >= 200.dp
    val open = Intent(ctx, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .also { i -> state?.openWeekday?.let { i.putExtra(ReminderNotifier.EXTRA_NAV, "${ReminderNotifier.NAV_DAY_PREFIX}$it") } }
    run {
        Box(
            modifier = GlanceModifier.fillMaxSize()
                .background(ImageProvider(R.drawable.widget_bg))
                .padding(12.dp)
                .clickable(actionStartActivity(open))
                .semantics { contentDescription = ctx.getString(R.string.widget_cd_open) },
        ) {
            if (state == null) {
                Text(ctx.getString(R.string.widget_label), style = TextStyle(color = c(Ink), fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            } else if (wide) {
                Row(modifier = GlanceModifier.fillMaxSize()) {
                    Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) { PlanBlock(ctx, state, wide = true) }
                    Spacer(GlanceModifier.width(12.dp))
                    Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) { WaterBlock(ctx, state, wide = true) }
                }
            } else {
                Column(modifier = GlanceModifier.fillMaxSize()) {
                    PlanBlock(ctx, state, wide = false)
                    Spacer(GlanceModifier.defaultWeight())
                    WaterBlock(ctx, state, wide = false)
                }
            }
        }
    }
}

private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun ColumnScope.PlanBlock(ctx: Context, s: WidgetState, wide: Boolean) {
    val dayName = AssistantContext.dayName(s.date)
    val (header, sub, third) = when (val p = s.plan) {
        WidgetPlan.Rest -> Triple(dayName, ctx.getString(R.string.widget_rest_day), null)
        is WidgetPlan.Swim -> Triple(
            ctx.getString(R.string.widget_header, dayName, p.title),
            p.minutes?.let { ctx.getString(R.string.widget_swim_minutes, it) } ?: ctx.getString(R.string.widget_swim_none),
            null,
        )
        is WidgetPlan.Lift -> Triple(
            ctx.getString(R.string.widget_header, dayName, p.title),
            when {
                p.exerciseCount == 0 -> ctx.getString(R.string.widget_no_moves)
                wide -> ctx.getString(R.string.widget_sets_moves, p.doneSets, p.plannedSets, p.exerciseCount)
                else -> ctx.getString(R.string.widget_sets, p.doneSets, p.plannedSets)
            },
            when {
                p.exerciseCount == 0 -> null
                p.allDone -> ctx.getString(R.string.widget_all_done)
                else -> ctx.getString(R.string.widget_next, p.next)
            },
        )
    }
    Text(header, style = TextStyle(color = c(Ink), fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    Text(sub, style = TextStyle(color = c(Lime), fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    val rest = s.restEndAtMs
    val wk = s.workout
    val tail = when {
        rest != null -> ctx.getString(R.string.widget_rest_timer, DAY_FORMAT.format(Instant.ofEpochMilli(rest).atZone(ZoneId.systemDefault())))
        wk is WorkoutButton.Active -> when {
            wk.allDone -> ctx.getString(R.string.widget_wk_active_done)
            wk.setNumber != null && wk.totalSets != null -> ctx.getString(R.string.widget_wk_active_set, wk.setNumber, wk.totalSets)
            else -> ctx.getString(R.string.widget_wk_active)
        }
        wk == WorkoutButton.Start && !wide -> null // kucukte yer dugmeye
        else -> third
    }
    if (tail != null) {
        val doneAll = (s.plan as? WidgetPlan.Lift)?.allDone == true && rest == null
        val lime = doneAll || (wk is WorkoutButton.Active && rest == null)
        Text(tail, style = TextStyle(color = c(if (lime) Lime else Muted), fontSize = 11.sp), maxLines = if (wide) 2 else 1)
    }
    if (wide) {
        Spacer(GlanceModifier.defaultWeight())
        if (wk != WorkoutButton.Hidden) WorkoutButtonView(ctx, s, wide = true) else ProteinLine(ctx, s)
    }
}

@Composable
private fun ProteinLine(ctx: Context, s: WidgetState) {
    val g = Math.round(s.proteinG).toInt()
    val target = s.proteinTargetG?.let { Math.round(it).toInt() }
    val text = if (target != null) ctx.getString(R.string.widget_protein_goal, g, target) else ctx.getString(R.string.widget_protein_only, g)
    val cd = if (target != null) ctx.getString(R.string.widget_cd_protein_goal, g, target) else ctx.getString(R.string.widget_cd_protein_only, g)
    Column(modifier = GlanceModifier.fillMaxWidth().semantics { contentDescription = cd }) {
        Text(text, style = TextStyle(color = c(Muted), fontSize = 11.sp), maxLines = 1)
        if (target != null) {
            Spacer(GlanceModifier.height(3.dp))
            LinearProgressIndicator(
                progress = WidgetLogic.ratio(s.proteinG, s.proteinTargetG),
                modifier = GlanceModifier.fillMaxWidth().height(3.dp),
                color = c(Muted),
                backgroundColor = c(Track),
            )
        }
    }
}

@Composable
private fun ColumnScope.WaterBlock(ctx: Context, s: WidgetState, wide: Boolean) {
    val cd = ctx.getString(R.string.widget_cd_water, s.waterMl, s.waterGoalMl)
    Column(modifier = GlanceModifier.fillMaxWidth().semantics { contentDescription = cd }) {
        Text(ctx.getString(R.string.widget_water, s.waterMl, s.waterGoalMl), style = TextStyle(color = c(Ink), fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        Spacer(GlanceModifier.height(3.dp))
        LinearProgressIndicator(
            progress = WidgetLogic.ratio(s.waterMl.toDouble(), s.waterGoalMl.toDouble()),
            modifier = GlanceModifier.fillMaxWidth().height(4.dp),
            color = c(Lime),
            backgroundColor = c(Track),
        )
    }
    Spacer(GlanceModifier.height(6.dp))
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WaterButton(ctx, 250, GlanceModifier.defaultWeight())
        if (wide) {
            Spacer(GlanceModifier.width(8.dp))
            WaterButton(ctx, 500, GlanceModifier.defaultWeight())
        }
        Spacer(GlanceModifier.width(8.dp))
        UndoButton(ctx, if (wide) GlanceModifier.width(44.dp) else GlanceModifier.width(36.dp))
    }
    if (wide) {
        // Protein, sol sutunda (PlanBlock) gosterilir.
    } else {
        Spacer(GlanceModifier.height(4.dp))
        if (s.workout != WorkoutButton.Hidden) WorkoutButtonView(ctx, s, wide = false) else ProteinLine(ctx, s)
    }
}

@Composable
private fun UndoButton(ctx: Context, modifier: GlanceModifier) {
    Box(
        modifier = modifier
            .height(30.dp)
            .background(ImageProvider(R.drawable.widget_btn_bg))
            .clickable(actionRunCallback<UndoWaterAction>())
            .semantics { contentDescription = ctx.getString(R.string.widget_cd_undo_water) },
        contentAlignment = Alignment.Center,
    ) {
        Text(ctx.getString(R.string.widget_undo), style = TextStyle(color = c(LimeInk), fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun WaterButton(ctx: Context, ml: Int, modifier: GlanceModifier) {
    val label = ctx.getString(if (ml == 250) R.string.widget_add_250 else R.string.widget_add_500)
    Box(
        modifier = modifier
            .height(30.dp)
            .background(ImageProvider(R.drawable.widget_btn_bg))
            .clickable(actionRunCallback<AddWaterAction>(actionParametersOf(ML_KEY to ml)))
            .semantics { contentDescription = ctx.getString(R.string.widget_cd_add_water, ml) },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = c(LimeInk), fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}
