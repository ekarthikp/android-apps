package com.ekarthikp.taipeitalk.audio

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.ekarthikp.taipeitalk.data.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Text-to-speech for Taiwan Mandarin (and English for the audio coach). */
class Speaker(private val ctx: Context, private val settings: SettingsStore) {
    enum class Status { LOADING, READY, MISSING_DATA, NO_CHINESE, NO_ENGINE }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var tts: TextToSpeech? = null
    private var en: TextToSpeech? = null
    @Volatile
    private var enReady = false
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val counter = AtomicInteger()

    private val _status = MutableStateFlow(Status.LOADING)
    val status: StateFlow<Status> = _status.asStateFlow()

    /** Text currently being spoken (for highlighting), or null. */
    private val _speaking = MutableStateFlow<String?>(null)
    val speaking: StateFlow<String?> = _speaking.asStateFlow()

    var engine: String = ""
        private set
    var mainlandFallback = false
        private set

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}
        override fun onDone(utteranceId: String?) = finish(utteranceId, true)
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finish(utteranceId, false)
        override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId, false)
        override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId, false)
    }

    private fun finish(id: String?, ok: Boolean) {
        if (id == null) return
        pending.remove(id)?.complete(ok)
        if (pending.isEmpty()) _speaking.value = null
    }

    fun installedEngines(): List<String> = try {
        ctx.packageManager.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
            .map { it.serviceInfo.packageName }.distinct()
    } catch (_: Exception) {
        emptyList()
    }

    private fun pickEngine(): String {
        val chosen = settings.value.ttsEngine
        val all = installedEngines()
        if (chosen.isNotEmpty() && chosen in all) return chosen
        return if ("com.google.android.tts" in all) "com.google.android.tts" else ""
    }

    fun start() {
        _status.value = Status.LOADING
        engine = pickEngine()
        val created = try {
            TextToSpeech(ctx, { st -> scope.launch { onInit(st) } }, engine.ifEmpty { null })
        } catch (_: Exception) {
            null
        }
        tts = created
        if (created == null) _status.value = Status.NO_ENGINE
    }

    fun restart() {
        shutdown()
        start()
    }

    fun shutdown() {
        pending.values.forEach { it.complete(false) }
        pending.clear()
        try { tts?.shutdown() } catch (_: Exception) {}
        try { en?.shutdown() } catch (_: Exception) {}
        tts = null
        en = null
        enReady = false
    }

    private fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            _status.value = Status.NO_ENGINE
            return
        }
        if (engine.isEmpty()) engine = try { t.defaultEngine ?: "" } catch (_: Exception) { "" }
        t.setOnUtteranceProgressListener(listener)
        val tries = listOf(Locale.TAIWAN, Locale.forLanguageTag("cmn-Hant-TW"), Locale.forLanguageTag("zh-Hant-TW"))
        var missingData = false
        for (loc in tries) {
            val r = try { t.setLanguage(loc) } catch (_: Exception) { TextToSpeech.LANG_NOT_SUPPORTED }
            if (r >= TextToSpeech.LANG_AVAILABLE) {
                mainlandFallback = false
                applyVoice(t)
                _status.value = Status.READY
                return
            }
            if (r == TextToSpeech.LANG_MISSING_DATA) missingData = true
        }
        val cn = try { t.setLanguage(Locale.CHINA) } catch (_: Exception) { TextToSpeech.LANG_NOT_SUPPORTED }
        if (cn >= TextToSpeech.LANG_AVAILABLE) {
            mainlandFallback = true
            applyVoice(t)
            _status.value = Status.READY
            return
        }
        _status.value = if (missingData || cn == TextToSpeech.LANG_MISSING_DATA) Status.MISSING_DATA else Status.NO_CHINESE
    }

    private fun applyVoice(t: TextToSpeech) {
        val wanted = settings.value.voiceName
        if (wanted.isEmpty()) return
        val v: Voice? = try {
            t.voices?.firstOrNull { it.name == wanted }
        } catch (_: Exception) {
            null
        }
        if (v != null) {
            try {
                t.setVoice(v)
            } catch (_: Exception) {
            }
        }
    }

    fun chineseVoices(): List<Voice> = try {
        tts?.voices.orEmpty().filter { v ->
            val l = v.locale
            (l.language == "zh" || l.language == "cmn") && !v.isNetworkConnectionRequired
        }.sortedWith(compareBy({ if (it.locale.country == "TW") 0 else 1 }, { it.name }))
    } catch (_: Exception) {
        emptyList()
    }

    fun setVoice(name: String) {
        settings.update { it.copy(voiceName = name) }
        val t = tts ?: return
        if (name.isEmpty()) {
            try { t.setLanguage(if (mainlandFallback) Locale.CHINA else Locale.TAIWAN) } catch (_: Exception) {}
        } else applyVoice(t)
    }

    /** Speak and wait until done. Returns false if speech failed or was interrupted. */
    suspend fun say(text: String, rate: Float = settings.value.speechRate, pitch: Float = 1f): Boolean {
        val t = tts ?: return false
        if (_status.value != Status.READY || text.isBlank()) return false
        val id = "z" + counter.incrementAndGet()
        val done = CompletableDeferred<Boolean>()
        pending[id] = done
        _speaking.value = text
        val r = try {
            t.setSpeechRate(rate.coerceIn(0.3f, 2f))
            t.setPitch(pitch.coerceIn(0.5f, 2f))
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (r != TextToSpeech.SUCCESS) {
            pending.remove(id)
            _speaking.value = null
            return false
        }
        val ok = withTimeoutOrNull(20_000) { done.await() } ?: false
        return ok
    }

    /** Fire-and-forget speech. */
    fun play(text: String, slow: Boolean = false, pitch: Float = 1f) {
        val rate = if (slow) 0.55f else settings.value.speechRate
        scope.launch { say(text, rate, pitch) }
    }

    fun stop() {
        try { tts?.stop() } catch (_: Exception) {}
        try { en?.stop() } catch (_: Exception) {}
        pending.values.forEach { it.complete(false) }
        pending.clear()
        _speaking.value = null
    }

    private fun ensureEnglish(): TextToSpeech? {
        en?.let { return it }
        val created = try {
            TextToSpeech(ctx, { st ->
                if (st == TextToSpeech.SUCCESS) {
                    val e = en
                    if (e != null) {
                        try {
                            e.setLanguage(Locale.US)
                            e.setOnUtteranceProgressListener(listener)
                            enReady = true
                        } catch (_: Exception) {
                        }
                    }
                }
            }, engine.ifEmpty { null })
        } catch (_: Exception) {
            null
        }
        en = created
        return created
    }

    /** Warm up the English voice (used by the audio coach). */
    fun prepareEnglish() {
        scope.launch { ensureEnglish() }
    }

    suspend fun sayEnglish(text: String): Boolean {
        val e = ensureEnglish() ?: return false
        var waited = 0
        while (!enReady && waited < 3000) {
            kotlinx.coroutines.delay(100)
            waited += 100
        }
        if (!enReady) return false
        val id = "e" + counter.incrementAndGet()
        val done = CompletableDeferred<Boolean>()
        pending[id] = done
        val r = try {
            e.setSpeechRate(1f)
            e.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (r != TextToSpeech.SUCCESS) {
            pending.remove(id)
            return false
        }
        return withTimeoutOrNull(20_000) { done.await() } ?: false
    }

    fun installVoiceIntent(): Intent =
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
            if (engine.isNotEmpty()) setPackage(engine)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun ttsSettingsIntent(): Intent = Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Short feedback beeps. */
object Sfx {
    private var gen: ToneGenerator? = null

    private fun generator(): ToneGenerator? {
        if (gen == null) gen = try { ToneGenerator(AudioManager.STREAM_MUSIC, 45) } catch (_: Exception) { null }
        return gen
    }

    fun correct() {
        try { generator()?.startTone(ToneGenerator.TONE_PROP_ACK, 120) } catch (_: Exception) {}
    }

    fun wrong() {
        try { generator()?.startTone(ToneGenerator.TONE_PROP_NACK, 160) } catch (_: Exception) {}
    }

    fun done() {
        try { generator()?.startTone(ToneGenerator.TONE_PROP_BEEP2, 200) } catch (_: Exception) {}
    }
}
