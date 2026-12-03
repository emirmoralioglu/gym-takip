package com.emir.gym

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.emir.gym.data.ActivityLog
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.CustomExercise
import com.emir.gym.data.Meal
import com.emir.gym.data.NewRecord
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.FormResult
import com.emir.gym.data.Records
import com.emir.gym.data.RestTimer
import com.emir.gym.data.SettingsStore
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.rest.PrefsEndStore
import com.emir.gym.rest.RestController
import com.emir.gym.rest.SystemAlarmScheduler
import com.emir.gym.rest.RestNotifier
import com.emir.gym.ui.FolderLogic
import com.emir.gym.ui.RowKey
import com.emir.gym.ui.RowState
import com.emir.gym.ui.SetGateway
import com.emir.gym.ui.SetNotice
import com.emir.gym.ui.SetRowsCore
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class GymViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = AppDatabase.get(app).workoutDao()
    private val prefs = app.getSharedPreferences("rest_timer", android.content.Context.MODE_PRIVATE)

    /** null = henuz yuklenmedi. */
    val entries: StateFlow<List<WorkoutEntry>?> =
        dao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val customExercises: StateFlow<List<CustomExercise>> =
        dao.observeCustom().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val planDao = AppDatabase.get(app).planDao()
    private val trackingDao = AppDatabase.get(app).trackingDao()
    private val settingsStore = SettingsStore(app)

    private fun <T> Flow<T>.hot(initial: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val planDays: StateFlow<List<PlanDay>> = planDao.observeDays().hot(emptyList())
    val planExercises: StateFlow<List<PlanExercise>> = planDao.observeExercises().hot(emptyList())
    val activities: StateFlow<List<ActivityLog>> = trackingDao.observeActivities().hot(emptyList())
    val meals: StateFlow<List<Meal>> = trackingDao.observeMeals().hot(emptyList())
    val waterLogs: StateFlow<List<WaterLog>> = trackingDao.observeWater().hot(emptyList())
    val bodyWeights: StateFlow<List<BodyWeight>> = trackingDao.observeBodyWeights().hot(emptyList())
    val goals: StateFlow<NutritionGoals> = settingsStore.goals
    val profile: StateFlow<com.emir.gym.data.BodyProfile> = settingsStore.profile
    private val bodyDao = AppDatabase.get(app).bodyMeasurementDao()
    val measurements: StateFlow<List<com.emir.gym.data.BodyMeasurement>> = bodyDao.observeAll().hot(emptyList())

    /** Ogun ve su akislari ilk verisini verdi mi (bos liste ile "henuz yuklenmedi" ayrimi). */
    val nutritionReady: StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(
            trackingDao.observeMeals().map { true },
            trackingDao.observeWater().map { true },
        ) { a, b -> a && b }.hot(false)

    /** Sohbet asistani (arka plan katmani); ilk kullanimda olusturulur. Arayuz sonraki turda baglanir. */
    val assistant: com.emir.gym.assistant.AssistantController by lazy {
        com.emir.gym.assistant.AssistantController(app, viewModelScope, settingsStore, workoutMutator = workoutBridge) { goals.value }
    }

    /**
     * Asistanin antrenman kaydi duzeltme/silme koprusu: arayuzun KULLANDIGI korumali yollardan gecer (deletedIds,
     * bekleyen duzenleme islerinin cancelAndJoin'i, satir baglari, rekor bildirimi). Asistan antrenman kaydina DAO ile dokunmaz.
     */
    private val workoutBridge = object : com.emir.gym.assistant.WorkoutMutator {
        override suspend fun update(entry: WorkoutEntry) = core.updateEntryGuarded(entry, core.bridgeJoinTimeoutMs)
        override suspend fun delete(entry: WorkoutEntry) = core.deleteEntryGuarded(entry, core.bridgeJoinTimeoutMs)
    }

    /** Sohbet ekraninin durumu (taslak, gorseller, olaylar); ekran dondurmede korunur. */
    val assistantUi: com.emir.gym.ui.AssistantUiModel by lazy {
        com.emir.gym.ui.AssistantUiModel(app, assistant, viewModelScope)
    }

    /** Kullaniciya gosterilecek mesaj (hata ya da bilgi). */
    val error = MutableStateFlow<String?>(null)

    /** Kayit sonrasi kirilan rekor; kullanici kapatana kadar bekler. */
    val newRecord = MutableStateFlow<NewRecord?>(null)

    private val rest = RestController(
        store = PrefsEndStore(app),
        alarms = SystemAlarmScheduler(app),
        scope = viewModelScope,
        fire = { RestNotifier.fire(app) },
        onDone = { error.value = "Dinlenme bitti" },
    )

    // Antrenman modu: bildirimden gelen baslat/+30 canli sayaca gitsin (iki ayri sayac olmasin).
    init { com.emir.gym.workout.RestBridge.controller = rest }

    override fun onCleared() {
        if (com.emir.gym.workout.RestBridge.controller === rest) com.emir.gym.workout.RestBridge.controller = null
        super.onCleared()
    }

    // Antrenman modu bildirimi: kayit (uygulamadan isaretleme/geri alma/ekstra set silme/Gecmis duzenleme) ya da
    // dinlenme degisince tek noktadan yenilenir; oturum yoksa hicbir sey yapmaz.
    init {
        viewModelScope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            kotlinx.coroutines.flow.combine(dao.observeAll(), rest.endAt) { a, b -> a.size to b }
                .debounce(300)
                .collect {
                    try { com.emir.gym.workout.WorkoutActions.syncFromApp(app) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
                }
        }
    }

    /** Antrenman modu (kilit ekrani bildirimi): baslat / bitir. */
    fun startWorkout(weekday: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try { com.emir.gym.workout.WorkoutActions.start(getApplication(), weekday) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error.value = "Antrenman başlatılamadı: ${e.message ?: "bilinmeyen hata"}" }
        }
    }

    /** Bildirimi yeniden hesaplayip gosterir (ayar degisti / izin verildi). */
    fun refreshWorkout() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try { com.emir.gym.workout.WorkoutActions.syncFromApp(getApplication()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    fun finishWorkout() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try { com.emir.gym.workout.WorkoutActions.finish(getApplication()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error.value = "Antrenman bitirilemedi: ${e.message ?: "bilinmeyen hata"}" }
        }
    }

    // Widget: veri ya da ayar degisince tek noktadan yenile (yazma yollarina tek tek cagri eklenmez).
    init {
        viewModelScope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            kotlinx.coroutines.flow.combine(
                listOf(
                    dao.observeAll(), planDao.observeDays(), planDao.observeExercises(),
                    trackingDao.observeActivities(), trackingDao.observeMeals(), trackingDao.observeWater(),
                    trackingDao.observeBodyWeights(), goals, settingsStore.reminders, rest.endAt,
                ),
            ) { it.size }.drop(1).debounce(400).collect { com.emir.gym.widget.WidgetUpdater.requestUpdate(app) }
        }
    }

    /** Dinlenme bitis zamani (System.currentTimeMillis); null = sayac yok. */
    val restEndAt: StateFlow<Long?> get() = rest.endAt

    /** Sayacin baslangic suresi (sn); halka orani icin. */
    val restTotalSeconds: StateFlow<Int> get() = rest.totalSeconds

    /** Duraklatildiysa kalan ms; calisirken null. restEndAt de duraklatinca null olur. */
    val restPausedLeftMs: StateFlow<Long?> get() = rest.pausedLeftMs

    /** Sayac her baslatildiginda artar (ilk sayacta bildirim izni istemek icin; yeniden aciliste artmaz). */
    val restStarts: StateFlow<Int> get() = rest.starts

    fun save(entry: WorkoutEntry) {
        // Rekor kontrolu kayit oncesi liste ile; yalnizca yazma basarili olursa gosterilir.
        val before = entries.value
        viewModelScope.launch {
            try {
                dao.upsert(entry)
                if (before != null) newRecord.value = Records.check(before, entry)
            } catch (e: Exception) {
                error.value = "Kaydedilemedi: ${e.message ?: "bilinmeyen hata"}"
            }
        }
    }

    /** Gecmis ekranindan silme; bagli bir set satiri varsa baglantisi da kaldirilir. */
    fun delete(entry: WorkoutEntry) = run("Silinemedi") { core.deleteEntryGuarded(entry) }

    /**
     * Tum Gecmis > "Gunu sil": o tarihin antrenman ve aktivite kayitlari tek islemde silinir.
     * Id'ler arayuz listesinden degil DB'den okunur; delete() ile ayni korumalar (deletedIds,
     * bekleyen duzenlemeler icin cancelAndJoin) silmeden ONCE uygulanir. Silme aninda sayilar/id'ler
     * onaylanan degerle uyusmazsa silinmez, onMismatch gercek sayilarla cagrilir.
     */
    fun deleteDay(epochDay: Long, expected: com.emir.gym.ui.DaySummary, onMismatch: (com.emir.gym.ui.DaySummary) -> Unit) = run("Gün silinemedi") {
        val db = AppDatabase.get(getApplication())
        val ids = dao.getByDay(epochDay).map { it.id }.toSet()
        deletedIds += ids
        var done = false
        try {
            val pending = core.rows.value.filterValues { it.entryId in ids }.keys.mapNotNull { editJobs.remove(it) }
            pending.forEach { it.cancelAndJoin() }
            val decision = db.withTransaction {
                val actualIds = dao.getByDay(epochDay).map { it.id }.toSet()
                val acts = trackingDao.countActivitiesByDay(epochDay)
                val d = com.emir.gym.ui.HistoryAllLogic.decideDayDelete(expected, ids, actualIds, acts)
                if (d is com.emir.gym.ui.DayDeleteDecision.Proceed) {
                    dao.deleteByDay(epochDay)
                    trackingDao.deleteActivitiesByDay(epochDay)
                }
                d
            }
            if (decision is com.emir.gym.ui.DayDeleteDecision.Mismatch) {
                onMismatch(decision.actual)
                return@run
            }
            done = true
        } finally {
            if (!done) deletedIds -= ids
        }
        core.rows.update { m -> m.mapValues { (_, st) -> if (st.entryId in ids) st.copy(entryId = null) else st } }
    }

    /**
     * Beslenme > "Bugunun suyunu sifirla": o gunun tum su kayitlari tek islemde silinir. Sayi/ml silme
     * aninda yeniden okunur; onaydakiyle uyusmazsa silinmez, onMismatch gercek ozetle cagrilir.
     */
    fun resetWaterDay(epochDay: Long, expected: com.emir.gym.ui.WaterSummary, onMismatch: (com.emir.gym.ui.WaterSummary) -> Unit) = run("Su sıfırlanamadı") {
        val db = AppDatabase.get(getApplication())
        val decision = db.withTransaction {
            val logs = trackingDao.getWaterByDay(epochDay)
            val d = com.emir.gym.ui.WaterUndoLogic.decideReset(expected, com.emir.gym.ui.WaterUndoLogic.summary(logs, epochDay))
            if (d is com.emir.gym.ui.WaterResetDecision.Proceed) trackingDao.deleteWaterByDay(epochDay)
            d
        }
        if (decision is com.emir.gym.ui.WaterResetDecision.Mismatch) onMismatch(decision.actual)
        com.emir.gym.widget.WidgetUpdater.requestUpdate(getApplication())
    }

    fun copyEntries(items: List<WorkoutEntry>) = run("Kopyalanamadı") {
        dao.insertAll(items)
        error.value = "${items.size} kayıt bugüne kopyalandı"
    }

    // ---- Gun klasoru: set satirlari <-> workout_entries ----

    private val core = SetRowsCore(viewModelScope, object : SetGateway {
        override fun entries() = this@GymViewModel.entries.value
        override suspend fun deleteEntry(e: WorkoutEntry) = dao.delete(e)
        override suspend fun writeEdited(e: WorkoutEntry, id: Long) {
            val before = entries.value
            dao.upsert(e)
            // Ayni bitmis deger icin rekor bir kez bildirilir.
            if (before != null && notifiedRecordFor[id] != e.weightKg to e.reps) {
                val rec = Records.check(before, e)
                if (rec != null) { newRecord.value = rec; notifiedRecordFor[id] = e.weightKg to e.reps }
            }
        }
        override fun error(msg: String) { this@GymViewModel.error.value = msg }
        override fun notice(n: SetNotice) {
            val res = when (n) {
                SetNotice.BUSY -> R.string.fix_set_busy
                SetNotice.NOT_LOADED -> R.string.fix_set_not_loaded
                SetNotice.NOT_SINGLE -> R.string.fix_set_not_single
            }
            this@GymViewModel.error.value = getApplication<Application>().getString(res)
        }
    })

    /** Set satirlari (yalnizca acik klasorun tarihi). Kayit eslemesi burada tutulur. */
    val setRows: StateFlow<Map<RowKey, RowState>> get() = core.rows
    private val pendingRows get() = core.pendingRows
    private val editJobs get() = core.editJobs
    private val deletedIds get() = core.deletedIds
    private val busyScopes get() = core.busyScopes

    fun syncRows(date: LocalDate, plan: List<PlanExercise>) = core.syncRows(date, plan)
    fun addExtraSet(plan: PlanExercise, epochDay: Long) = core.addExtraSet(plan, epochDay)
    fun removeExtraSet(key: RowKey, plan: PlanExercise, expectedEntryId: Long?) = core.removeExtraSet(key, plan, expectedEntryId)
    fun editRow(key: RowKey, plan: PlanExercise, kg: String, reps: String) = core.editRow(key, plan, kg, reps)

    private val notifiedRecordFor = mutableMapOf<Long, Pair<Double, Int>>()

    /** Seti isaretler (kayit yazar, dinlenme sayacini baslatir) ya da geri alir (kaydi siler). */
    fun toggleSet(key: RowKey, plan: PlanExercise, done: Boolean) {
        val row = core.rows.value[key] ?: return
        if (key in pendingRows || (key.planId to key.epochDay) in busyScopes) return
        if (done) {
            if (row.done) return
            val hint = entries.value?.let { FolderLogic.lastKg(plan.name, it, key.epochDay) }
            val r = FolderLogic.toEntry(0, key.epochDay, plan, row, hint)
            if (r is FormResult.Error) { error.value = r.message; return }
            val entry = (r as FormResult.Ok).entry
            val before = entries.value
            pendingRows += key
            viewModelScope.launch {
                try {
                    val id = dao.upsert(entry)
                    core.rows.update { m ->
                        if (key in m) m + (key to RowState(FolderLogic.kgText(entry.weightKg), entry.reps.toString(), id)) else m
                    }
                    if (before != null) {
                        newRecord.value = Records.check(before, entry)
                        if (newRecord.value != null) notifiedRecordFor[id] = entry.weightKg to entry.reps
                    }
                    startRest(plan.restSeconds)
                } catch (e: Exception) {
                    error.value = "Kaydedilemedi: ${e.message ?: "bilinmeyen hata"}"
                } finally {
                    pendingRows -= key
                    core.lastSync?.let { (d, p) -> syncRows(d, p) }
                }
            }
        } else {
            val id = row.entryId ?: return
            val entry = entries.value?.firstOrNull { it.id == id }
            if (entry == null) { error.value = "Kayıt henüz yüklenmedi; tekrar dene"; return }
            if (!FolderLogic.isBoundTo(entry, key.epochDay, plan)) {
                // Kayit artik tek setlik degil (Gecmis'ten duzenlenmis): asla silinmez, yalnizca baglanti kopar.
                editJobs.remove(key)?.cancel()
                core.rows.update { m -> m[key]?.let { m + (key to it.copy(entryId = null)) } ?: m }
                error.value = "Bu kayıt artık tek set değil; silinmedi. Geçmiş bölümünden düzenle"
                return
            }
            val pendingEdit = editJobs.remove(key)
            deletedIds += id
            pendingRows += key
            viewModelScope.launch {
                try {
                    // Bekleyen duzenleme bitmeden silinmez; silinen kayit yeniden yazilamaz.
                    pendingEdit?.cancelAndJoin()
                    dao.delete(entry)
                    core.rows.update { m -> m[key]?.let { m + (key to it.copy(entryId = null)) } ?: m }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    deletedIds -= id
                    throw e
                } catch (e: Exception) {
                    deletedIds -= id
                    error.value = "Silinemedi: ${e.message ?: "bilinmeyen hata"}"
                } finally {
                    pendingRows -= key
                }
            }
        }
    }

    /** Onceki gunun degerlerini tamamlanmamis satirlara yazar (kayit yazmaz). Doner: degisen satir sayisi. */
    fun fillRows(plan: List<PlanExercise>, source: LocalDate): Int {
        val all = entries.value ?: return 0
        val src = all.filter { it.epochDay == source.toEpochDay() }
        val (rows, changed) = FolderLogic.fillFromSource(core.rows.value, plan, src)
        core.rows.value = rows
        return changed
    }

    fun addCustomExercise(ex: CustomExercise) = run("Egzersiz eklenemedi") {
        if (dao.insertCustom(ex) == -1L) error.value = "Bu egzersiz zaten listede var"
    }

    fun addPlanExercise(ex: PlanExercise) = run("Plana eklenemedi") { planDao.add(ex) }
    fun updatePlanExercise(ex: PlanExercise) = run("Plan güncellenemedi") { planDao.update(ex) }
    fun removePlanExercise(ex: PlanExercise) = run("Plandan silinemedi") { planDao.remove(ex) }
    fun reorderPlan(weekday: Int, orderedIds: List<Long>) = run("Sıra değiştirilemedi") { planDao.reorder(weekday, orderedIds) }
    fun updatePlanDay(day: PlanDay) = run("Gün güncellenemedi") { planDao.upsertDay(day) }

    fun saveActivity(log: ActivityLog) = run("Aktivite kaydedilemedi") { trackingDao.upsertActivity(log) }
    fun deleteActivity(log: ActivityLog) = run("Aktivite silinemedi") { trackingDao.deleteActivity(log) }
    fun saveMeal(meal: Meal) = run("Öğün kaydedilemedi") { trackingDao.upsertMeal(meal) }
    /** Ogunu yazar; yalnizca yazma basarili olursa [onSaved] cagrilir (hatada mesaj verilir). */
    fun saveMealThen(meal: Meal, onSaved: () -> Unit) {
        viewModelScope.launch {
            val ok = try { trackingDao.upsertMeal(meal); true } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error.value = "Öğün kaydedilemedi: ${e.message ?: "bilinmeyen hata"}"; false
            }
            if (ok) onSaved()
        }
    }

    fun deleteMeal(meal: Meal) = run("Öğün silinemedi") { trackingDao.deleteMeal(meal) }
    fun saveWater(log: WaterLog) = run("Su kaydedilemedi") { trackingDao.upsertWater(log) }
    fun deleteWater(log: WaterLog) = run("Su silinemedi") { trackingDao.deleteWater(log) }
    fun saveBodyWeight(w: BodyWeight) = run("Kilo kaydedilemedi") { trackingDao.upsertBodyWeight(w) }
    fun deleteBodyWeight(w: BodyWeight) = run("Kilo silinemedi") { trackingDao.deleteBodyWeight(w) }

    /** Ayar yazimlari gecersiz degerde false doner ve mesaj verir. */
    fun setBodyWeightGoal(kg: Double?) = report(settingsStore.setBodyWeight(kg), "Geçersiz kilo")
    fun setProteinRange(min: Double, max: Double) = report(settingsStore.setProteinRange(min, max), "Geçersiz protein aralığı")
    fun setWaterGoal(ml: Int) = report(settingsStore.setWaterGoal(ml), "Geçersiz su hedefi")
    fun setCalorieGoal(kcal: Int?) = report(settingsStore.setCalorieGoal(kcal), "Geçersiz kalori hedefi")

    // ---- Hatirlatmalar ----

    val reminders: StateFlow<com.emir.gym.data.ReminderSettings> = settingsStore.reminders

    /** Bildirimden gelen hedef ("nutrition" / "report"); arayuz isleyince [clearNav] ile temizler. */
    val pendingNav = MutableStateFlow<String?>(null)
    fun clearNav() { pendingNav.value = null }

    /** Hatirlatma ayarini dogrular, yazar ve alarmlari yeniden kurar (kapaliysa iptal eder). */
    fun updateReminders(r: com.emir.gym.data.ReminderSettings): Boolean {
        val err = com.emir.gym.data.ReminderRules.validate(r)
        if (err != null) { error.value = err; return false }
        if (!settingsStore.setReminders(r)) { error.value = "Hatırlatma ayarı kaydedilemedi"; return false }
        com.emir.gym.reminder.ReminderScheduler.rescheduleAll(getApplication())
        return true
    }

    val calorieChoice: StateFlow<com.emir.gym.data.CalorieChoice> = settingsStore.calorieChoice
    fun setCalorieChoice(c: com.emir.gym.data.CalorieChoice) = settingsStore.setCalorieChoice(c)

    fun setProfile(p: com.emir.gym.data.BodyProfile) = report(settingsStore.setProfile(p), "Geçersiz profil")
    fun saveMeasurement(m: com.emir.gym.data.BodyMeasurement) {
        if (!com.emir.gym.data.BodyLogic.validMeasurement(m)) { error.value = "Geçersiz ölçü"; return }
        run("Ölçü kaydedilemedi") { bodyDao.upsert(m) }
    }
    fun deleteMeasurement(m: com.emir.gym.data.BodyMeasurement) = run("Ölçü silinemedi") { bodyDao.delete(m) }

    // Vucut fotograflari (Faz 16): dosyalar filesDir/body_photos, satirlar body_photos tablosunda.
    private val photoDao = AppDatabase.get(app).bodyPhotoDao()
    private val photoStore by lazy { com.emir.gym.photos.BodyPhotoStore(app) }
    val bodyPhotos: StateFlow<List<com.emir.gym.data.BodyPhoto>> = photoDao.observeAll().hot(emptyList())

    // Acilista sahipsiz dosya supurucusu (son 60 sn icinde yazilanlara dokunmaz).
    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val referenced = photoDao.fileNames().flatMap { listOf(it.fileName, it.thumbName) }.toSet()
                photoStore.sweep(referenced)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("BodyPhotos", "supurme basarisiz", e)
            }
        }
    }

    /** Once dosyalar yazilir, sonra DB satiri; DB hatasinda dosyalar silinir. [onDone]: ana is parcaciginda, basari. */
    fun addBodyPhoto(uri: android.net.Uri, angle: String, epochDay: Long, note: String, onDone: (Boolean) -> Unit) {
        val cleaned = com.emir.gym.photos.BodyPhotoLogic.cleanNote(note)
        val today = java.time.LocalDate.now().toEpochDay()
        val bad = when {
            !com.emir.gym.photos.BodyPhotoLogic.validAngle(angle) -> "Geçersiz açı"
            com.emir.gym.photos.BodyPhotoLogic.isFuture(epochDay, today) -> "Gelecek tarih seçilemez"
            cleaned == null -> "Not en fazla ${com.emir.gym.photos.BodyPhotoLogic.MAX_NOTE} karakter olabilir"
            else -> null
        }
        if (bad != null) { error.value = bad; onDone(false); return }
        viewModelScope.launch {
            var ok = false
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    val stored = photoStore.prepareAndWrite { resolver.openInputStream(uri) }
                    try {
                        photoDao.insert(
                            com.emir.gym.data.BodyPhoto(
                                epochDay = epochDay, angle = angle, fileName = stored.fileName, thumbName = stored.thumbName,
                                note = cleaned.orEmpty(), createdAt = System.currentTimeMillis(),
                            )
                        )
                    } catch (e: Exception) {
                        photoStore.deleteFiles(stored.fileName, stored.thumbName)
                        throw e
                    }
                }
                ok = true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: com.emir.gym.assistant.ImageException) { error.value = e.message ?: "Fotoğraf eklenemedi" }
            catch (e: Exception) { error.value = "Fotoğraf kaydedilemedi: ${e.message ?: "bilinmeyen hata"}" }
            onDone(ok)
        }
    }

    fun updateBodyPhoto(id: Long, angle: String, epochDay: Long, note: String): Boolean {
        val cleaned = com.emir.gym.photos.BodyPhotoLogic.cleanNote(note)
        val bad = when {
            !com.emir.gym.photos.BodyPhotoLogic.validAngle(angle) -> "Geçersiz açı"
            com.emir.gym.photos.BodyPhotoLogic.isFuture(epochDay, java.time.LocalDate.now().toEpochDay()) -> "Gelecek tarih seçilemez"
            cleaned == null -> "Not en fazla ${com.emir.gym.photos.BodyPhotoLogic.MAX_NOTE} karakter olabilir"
            else -> null
        }
        if (bad != null) { error.value = bad; return false }
        run("Fotoğraf güncellenemedi") { photoDao.update(id, epochDay, angle, cleaned.orEmpty()) }
        return true
    }

    /** Once DB satiri, sonra dosyalar; dosya silinemezse log + acilis supurucusu temizler. */
    fun deleteBodyPhoto(p: com.emir.gym.data.BodyPhoto) {
        viewModelScope.launch {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    photoDao.delete(p.id)
                    if (!photoStore.deleteFiles(p.fileName, p.thumbName)) android.util.Log.w("BodyPhotos", "dosyalar silinemedi; sahipsiz olarak taranacak")
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { error.value = "Fotoğraf silinemedi: ${e.message ?: "bilinmeyen hata"}" }
        }
    }

    /** Arayuz icin: dosya adi -> dosya (klasor disina cikmaz). */
    fun bodyPhotoFile(name: String): java.io.File? = photoStore.fileOrNull(name)

    private fun report(ok: Boolean, msg: String): Boolean { if (!ok) error.value = msg; return ok }

    fun notify(msg: String) { error.value = msg }
    fun clearError() { error.value = null }
    fun clearNewRecord() { newRecord.value = null }

    fun startRest(seconds: Int) = rest.start(seconds)
    fun cancelRest() = rest.cancel()
    fun pauseRest() = rest.pause()
    fun resumeRest() = rest.resume()

    /** Calisan ya da duraklatilmis sayaca saniye ekler. */
    fun addRest(seconds: Int) = rest.add(seconds)

    // --- Plan sablonlari (Faz 22) ---
    private val templateService = com.emir.gym.data.PlanTemplateService(
        store = com.emir.gym.data.RoomPlanTemplateStore(AppDatabase.get(app)),
        sessionActive = { com.emir.gym.workout.WorkoutSession(app).load().active },
    )
    /** null = henuz yuklenmedi. */
    val planTemplates: StateFlow<List<com.emir.gym.data.PlanTemplate>?> =
        AppDatabase.get(app).planTemplateDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val templateBusy: StateFlow<Boolean> = templateService.busy

    private fun nameErrorText(e: com.emir.gym.data.TemplateNameError): String {
        val a = getApplication<Application>()
        return when (e) {
            com.emir.gym.data.TemplateNameError.EMPTY -> a.getString(R.string.tpl_err_name_empty)
            com.emir.gym.data.TemplateNameError.TOO_LONG -> a.getString(R.string.tpl_err_name_long, com.emir.gym.data.PlanTemplateLogic.MAX_NAME)
            com.emir.gym.data.TemplateNameError.RESERVED -> a.getString(R.string.tpl_err_name_reserved)
            com.emir.gym.data.TemplateNameError.TAKEN -> a.getString(R.string.tpl_err_name_taken)
        }
    }

    /** Sablonu uygular; sonuc snackbar ile bildirilir. [onDone] ana is parcacliginda, basariyla bittiyse true. */
    fun applyTemplate(data: com.emir.gym.data.TemplateData, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val a = getApplication<Application>()
            val out = templateService.apply(data)
            when (out) {
                is com.emir.gym.data.ApplyOutcome.Applied -> {
                    com.emir.gym.widget.WidgetUpdater.requestUpdate(a)
                    notify(a.getString(R.string.tpl_applied, out.backupName))
                }
                com.emir.gym.data.ApplyOutcome.SessionActive -> notify(a.getString(R.string.tpl_session_active))
                com.emir.gym.data.ApplyOutcome.Busy -> notify(a.getString(R.string.tpl_err_busy))
                com.emir.gym.data.ApplyOutcome.LimitReached ->
                    notify(a.getString(R.string.tpl_err_limit, com.emir.gym.data.PlanTemplateLogic.MAX_USER_TEMPLATES))
                is com.emir.gym.data.ApplyOutcome.Invalid -> notify(a.getString(R.string.tpl_err_invalid, out.reason))
                is com.emir.gym.data.ApplyOutcome.Failed -> notify(a.getString(R.string.tpl_err_failed, out.reason))
            }
            onDone(out is com.emir.gym.data.ApplyOutcome.Applied)
        }
    }

    /** Mevcut plani kullanici sablonu olarak kaydeder. [onDone]: basariliysa true. */
    fun saveCurrentPlanAsTemplate(name: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val a = getApplication<Application>()
            val out = templateService.saveCurrent(name)
            when (out) {
                is com.emir.gym.data.SaveOutcome.Saved -> notify(a.getString(R.string.tpl_saved))
                is com.emir.gym.data.SaveOutcome.NameInvalid -> notify(nameErrorText(out.error))
                com.emir.gym.data.SaveOutcome.LimitReached ->
                    notify(a.getString(R.string.tpl_err_limit, com.emir.gym.data.PlanTemplateLogic.MAX_USER_TEMPLATES))
                com.emir.gym.data.SaveOutcome.Busy -> notify(a.getString(R.string.tpl_err_busy))
                is com.emir.gym.data.SaveOutcome.Failed -> notify(a.getString(R.string.tpl_err_failed_plain, out.reason))
            }
            onDone(out is com.emir.gym.data.SaveOutcome.Saved)
        }
    }

    fun renameTemplate(id: Long, name: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val a = getApplication<Application>()
            val out = templateService.rename(id, name)
            when (out) {
                com.emir.gym.data.EditOutcome.Done -> notify(a.getString(R.string.tpl_renamed))
                is com.emir.gym.data.EditOutcome.NameInvalid -> notify(nameErrorText(out.error))
                com.emir.gym.data.EditOutcome.NotFound -> notify(a.getString(R.string.tpl_err_not_found))
                com.emir.gym.data.EditOutcome.Busy -> notify(a.getString(R.string.tpl_err_busy))
                is com.emir.gym.data.EditOutcome.Failed -> notify(a.getString(R.string.tpl_err_failed_plain, out.reason))
            }
            onDone(out is com.emir.gym.data.EditOutcome.Done)
        }
    }

    fun deleteTemplate(id: Long) {
        viewModelScope.launch {
            val a = getApplication<Application>()
            when (val out = templateService.delete(id)) {
                com.emir.gym.data.EditOutcome.Done -> notify(a.getString(R.string.tpl_deleted))
                com.emir.gym.data.EditOutcome.NotFound -> notify(a.getString(R.string.tpl_err_not_found))
                com.emir.gym.data.EditOutcome.Busy -> notify(a.getString(R.string.tpl_err_busy))
                is com.emir.gym.data.EditOutcome.Failed -> notify(a.getString(R.string.tpl_err_failed_plain, out.reason))
                else -> Unit
            }
        }
    }

    private fun run(msg: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block() } catch (e: Exception) { error.value = "$msg: ${e.message ?: "bilinmeyen hata"}" }
        }
    }

    private companion object {
        const val KEY_END = "end_at"
        const val EDIT_DEBOUNCE_MS = 700L
    }
}
