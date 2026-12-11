package com.ekarthikp.taipeitalk.audio

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.ekarthikp.taipeitalk.core.PitchAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.max

/** Android speech recognition in Taiwan Mandarin. Must be collected on the main thread. */
class SpeechInput(private val ctx: Context) {
    sealed class Event {
        data object Ready : Event()
        data object Begin : Event()
        data class Level(val rmsDb: Float) : Event()
        data class Partial(val text: String) : Event()
        data class Final(val results: List<String>) : Event()
        data class Failed(val code: Int, val message: String) : Event()
    }

    data class Service(val component: ComponentName, val label: String)

    fun services(): List<Service> = try {
        ctx.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).map {
            val si = it.serviceInfo
            Service(ComponentName(si.packageName, si.name), it.loadLabel(ctx.packageManager)?.toString() ?: si.packageName)
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun available(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(ctx) || services().isNotEmpty()
    } catch (_: Exception) {
        false
    }

    private fun choose(pref: String): ComponentName? {
        val all = services().map { it.component }
        if (pref.isNotEmpty()) all.firstOrNull { it.flattenToString() == pref }?.let { return it }
        return all.firstOrNull { it.packageName == "com.google.android.googlequicksearchbox" }
            ?: all.firstOrNull { it.packageName == "com.google.android.tts" }
    }

    fun listen(preferred: String, language: String = "zh-TW"): Flow<Event> = callbackFlow {
        val component = choose(preferred)
        val rec = try {
            if (component != null) SpeechRecognizer.createSpeechRecognizer(ctx, component)
            else SpeechRecognizer.createSpeechRecognizer(ctx)
        } catch (e: Exception) {
            null
        }
        if (rec == null) {
            trySend(Event.Failed(-1, "Speech recognition isn't available on this phone."))
            close()
            awaitClose { }
            return@callbackFlow
        }
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { trySend(Event.Ready) }
            override fun onBeginningOfSpeech() { trySend(Event.Begin) }
            override fun onRmsChanged(rmsdB: Float) { trySend(Event.Level(rmsdB)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                trySend(Event.Failed(error, message(error)))
                close()
            }

            override fun onResults(results: Bundle?) {
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                trySend(Event.Final(list))
                close()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }?.let { trySend(Event.Partial(it)) }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
        }
        try {
            rec.startListening(intent)
        } catch (e: Exception) {
            trySend(Event.Failed(-1, "Couldn't start the microphone: ${e.message}"))
            close()
        }
        awaitClose {
            try { rec.cancel() } catch (_: Exception) {}
            try { rec.destroy() } catch (_: Exception) {}
        }
    }

    companion object {
        fun message(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Try again, a little louder."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything. Tap the mic and speak."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Speech recognition needs internet (or Google's offline Chinese pack)."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow microphone access to practise speaking."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The recogniser is busy. Try again in a second."
            SpeechRecognizer.ERROR_AUDIO -> "The microphone isn't working right now."
            SpeechRecognizer.ERROR_SERVER -> "The speech server had a problem. Try again."
            12, 13 -> "Chinese (Taiwan) isn't available in your speech service. Pick Google in Settings → Speaking."
            else -> "Speech recognition stopped (code $code). Try again."
        }
    }
}

/** Records from the microphone and tracks pitch for the Tone Lab. */
class PitchRecorder {
    @SuppressLint("MissingPermission")
    suspend fun record(maxMs: Long, shouldStop: () -> Boolean, onFrames: (PitchAnalyzer) -> Unit): PitchAnalyzer =
        withContext(Dispatchers.Default) {
            val sr = 16000
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, sr, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, max(minBuf, sr / 2),
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                throw IllegalStateException("The microphone is busy or not allowed.")
            }
            val pa = PitchAnalyzer(sr)
            val buf = ShortArray(sr / 50)
            rec.startRecording()
            try {
                val start = System.currentTimeMillis()
                var voiced = 0
                var silentFrames = 0
                while (currentCoroutineContext().isActive) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) break
                    if (n == 0) continue
                    val before = pa.f0.size
                    if (pa.push(buf, n) > 0) {
                        for (k in before until pa.f0.size) {
                            if (pa.f0[k] > 0f) {
                                voiced++
                                silentFrames = 0
                            } else if (voiced > 8) silentFrames++
                        }
                        onFrames(pa)
                        if (voiced > 8 && silentFrames > 70) break
                    }
                    if (System.currentTimeMillis() - start > maxMs || shouldStop()) break
                }
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
            }
            pa
        }
}
