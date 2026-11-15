package com.kk.moveburst

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Beeps and buzzes so you can follow along without staring at the screen. */
class Feedback(context: Context) {
    var soundOn = true
    var vibrateOn = true

    private var tone: ToneGenerator? = try {
        ToneGenerator(AudioManager.STREAM_MUSIC, 85)
    } catch (e: RuntimeException) {
        null // some devices refuse; the app still works silently
    }

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    /** Countdown beep for the last 3 seconds. */
    fun tick() {
        beep(ToneGenerator.TONE_PROP_BEEP, 120)
        buzz(longArrayOf(0, 40))
    }

    /** Start of a work interval. */
    fun go() {
        beep(ToneGenerator.TONE_PROP_BEEP2, 350)
        buzz(longArrayOf(0, 120, 80, 120))
    }

    /** Start of a rest. */
    fun rest() {
        beep(ToneGenerator.TONE_PROP_ACK, 250)
        buzz(longArrayOf(0, 250))
    }

    fun celebrate() {
        beep(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 500)
        buzz(longArrayOf(0, 80, 60, 80, 60, 200))
    }

    private fun beep(toneType: Int, ms: Int) {
        if (!soundOn) return
        try {
            tone?.startTone(toneType, ms)
        } catch (e: RuntimeException) {
            // ignore
        }
    }

    private fun buzz(pattern: LongArray) {
        val v = vibrator ?: return
        if (!vibrateOn || !v.hasVibrator()) return
        try {
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (e: RuntimeException) {
            // ignore
        }
    }

    fun release() {
        tone?.release()
        tone = null
    }
}
