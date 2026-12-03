package com.emir.gym.ui

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Sesli giris: saf yardimcilar (Android'siz birim test). Uygulama sesi kaydetmez ve RECORD_AUDIO istemez;
 * sistemin konusma tanima arayuzu ([RecognizerIntent]) kendi izniyle dinler, biz yalniz metni aliriz.
 */
object VoiceInput {
    const val LANGUAGE = "tr-TR"
    const val MAX_RESULTS = 5

    /** Niyetin sabit parametreleri (test edilir); [prompt] yalniz kullaniciya gosterilen metin. */
    fun extras(prompt: String): Map<String, Any> = mapOf(
        RecognizerIntent.EXTRA_LANGUAGE_MODEL to RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
        RecognizerIntent.EXTRA_LANGUAGE to LANGUAGE,
        RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE to LANGUAGE,
        RecognizerIntent.EXTRA_PROMPT to prompt,
        RecognizerIntent.EXTRA_MAX_RESULTS to MAX_RESULTS,
    )

    fun buildIntent(prompt: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        extras(prompt).forEach { (k, v) ->
            when (v) {
                is String -> putExtra(k, v)
                is Int -> putExtra(k, v)
            }
        }
    }

    /** Tek satir, bas/son ve ardisik bosluklar temizlenmis; harf buyuklugune dokunulmaz (Turkce i/I tuzagi). */
    fun clean(raw: String): String = raw.replace(Regex("\\s+"), " ").trim()

    /** Tanima sonuclarindan en iyi (ilk bos olmayan) eslesme; yoksa null. */
    fun best(results: List<String>?): String? = results?.asSequence()?.map(::clean)?.firstOrNull { it.isNotEmpty() }

    sealed interface Merge {
        /** Eklenecek metin yok: alan degismez. */
        object Unchanged : Merge

        /** Tam sigdi. */
        data class Ok(val text: String) : Merge

        /** Ust sinira kirpildi; kullaniciya uyari verilir, kendiliginden gonderilmez. */
        data class Truncated(val text: String) : Merge

        /** Alanda hic yer yok: ses metni eklenmedi, alan degismez. */
        object NoRoom : Merge
    }

    /** Dolu alana araya bosluk koyarak EKLER (uzerine yazmaz); [max] asilirsa kirpar, yer yoksa reddeder. */
    fun merge(current: String, spoken: String, max: Int): Merge {
        val add = clean(spoken)
        if (add.isEmpty()) return Merge.Unchanged
        val base = if (current.isBlank()) "" else current
        val sep = if (base.isEmpty() || base.last().isWhitespace()) "" else " "
        val joined = base + sep + add
        if (joined.length <= max) return Merge.Ok(joined)
        if (base.length + sep.length >= max) return Merge.NoRoom
        return Merge.Truncated(joined.take(max))
    }

    /** Kendiliginden gonder: yalniz ayar acikken ve metin eksiksiz sigdiginda. */
    fun shouldAutoSend(setting: Boolean, merge: Merge): Boolean = setting && merge is Merge.Ok

    /** Dugme yalniz kurulu ve mesgul degilken baslatilir. */
    fun canStart(configured: Boolean, blocked: Boolean): Boolean = configured && !blocked

    /** Sonuc isleme karari: yeni taslak, uyari ve gonderilsin mi. */
    data class Outcome(val draft: String, val warn: Warn?, val send: Boolean)

    enum class Warn { TOO_LONG, NO_ROOM }

    fun process(current: String, results: List<String>?, autoSend: Boolean, max: Int): Outcome {
        val spoken = best(results) ?: return Outcome(current, null, false)
        val m = merge(current, spoken, max)
        return when (m) {
            Merge.Unchanged -> Outcome(current, null, false)
            Merge.NoRoom -> Outcome(current, Warn.NO_ROOM, false)
            is Merge.Truncated -> Outcome(m.text, Warn.TOO_LONG, false)
            is Merge.Ok -> Outcome(m.text, null, shouldAutoSend(autoSend, m))
        }
    }
}

/**
 * Tek seferlik tetik (uzun basma: sohbeti ac + mikrofonu baslat). [consume] bayragi aninda indirir; boylece
 * yeniden olusturma, geri tusu ya da ekrana tekrar giris ikinci kez baslatmaz.
 */
class VoiceTrigger {
    var pending by mutableStateOf(false)
        private set

    fun request() { pending = true }

    /** @return true: tetik bu cagriyla tuketildi (yalniz bir kez). */
    fun consume(): Boolean {
        if (!pending) return false
        pending = false
        return true
    }
}
