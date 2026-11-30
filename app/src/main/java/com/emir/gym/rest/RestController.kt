package com.emir.gym.rest

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Arka plan alarmi (AlarmManager'in ince arayuzu); null = alarmi iptal et. */
interface AlarmScheduler {
    fun sync(endAtMs: Long?)
}

/** Kayitli bitis zamani (SharedPreferences'in ince arayuzu). */
interface EndStore {
    fun get(): Long?
    fun put(ms: Long)
    fun clear()
}

/**
 * Dinlenme sayaci durumu ve alarm esitleme (Android'siz; GymViewModel kullanir).
 * Bitis zamani saklanir; alarm her bitis degisikliginde yeniden kurulur, iptal/duraklatta ve
 * suresi gecmis kayitta temizlenir.
 */
class RestController(
    private val store: EndStore,
    private val alarms: AlarmScheduler,
    private val scope: CoroutineScope,
    private val fire: () -> Unit,
    private val onDone: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val endAt = MutableStateFlow<Long?>(null)
    val totalSeconds = MutableStateFlow(0)
    val pausedLeftMs = MutableStateFlow<Long?>(null)

    /** Sayac her baslatildiginda artar (yeniden aciliste artmaz). */
    val starts = MutableStateFlow(0)
    private var job: Job? = null

    init {
        // Surec olduyse sayac zaman damgasindan devam eder; suresi gectiyse temizlenir.
        val saved = store.get() ?: 0L
        if (saved > clock()) {
            totalSeconds.value = ((saved - clock() + 999) / 1000).toInt()
            schedule(saved)
        } else {
            store.clear()
            alarms.sync(null) // suresi gecmis sayacin artik alarmi kalmasin
        }
    }

    fun start(seconds: Int) {
        pausedLeftMs.value = null
        totalSeconds.value = seconds
        val end = clock() + seconds * 1000L
        store.put(end)
        schedule(end)
        starts.value += 1
    }

    fun cancel() {
        job?.cancel()
        endAt.value = null
        pausedLeftMs.value = null
        store.clear()
        alarms.sync(null)
    }

    fun pause() {
        val end = endAt.value ?: return
        pausedLeftMs.value = maxOf(0L, end - clock())
        job?.cancel()
        endAt.value = null
        store.clear()
        alarms.sync(null)
    }

    fun resume() {
        val left = pausedLeftMs.value ?: return
        pausedLeftMs.value = null
        val end = clock() + left
        store.put(end)
        schedule(end)
    }

    /** Calisan ya da duraklatilmis sayaca saniye ekler. */
    fun add(seconds: Int) {
        pausedLeftMs.value?.let {
            pausedLeftMs.value = it + seconds * 1000L
            totalSeconds.value += seconds
            return
        }
        val end = endAt.value ?: return
        totalSeconds.value += seconds
        val newEnd = end + seconds * 1000L
        store.put(newEnd)
        schedule(newEnd)
    }

    private fun schedule(end: Long) {
        job?.cancel()
        endAt.value = end
        // Arka planda (uygulama kapaliyken) bitis alarmi; ekleme/devam/yeniden aciliste yeni bitisle degisir.
        alarms.sync(end)
        job = scope.launch {
            // Sistem uykudayken gecikme uzayabilir; bitis her seferinde saatle yeniden olculur.
            while (clock() < end) delay(maxOf(50L, minOf(1000L, end - clock())))
            // Bitisi alarm ile bu dongu arasinda yalnizca biri sahiplenir: cift titresim olmaz.
            val mine = RestAlarmLogic.claim(store, end)
            alarms.sync(null)
            if (mine) fire()
            endAt.value = null
            store.clear()
            onDone()
        }
    }
}
