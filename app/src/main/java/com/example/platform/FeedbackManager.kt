package com.example.platform

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Lightweight optional audio & haptic cue helper.
 * Fails silently if hardware vibrator or audio stream is unavailable.
 */
class FeedbackManager(
    context: Context,
) {
    private val appContext = context.applicationContext

    fun signalAction(soundEnabled: Boolean, hapticsEnabled: Boolean, durationMs: Long = 35L) {
        if (hapticsEnabled) vibrate(durationMs)
        if (soundEnabled) playTone(ToneGenerator.TONE_PROP_BEEP, 55)
    }

    fun signalWarning(soundEnabled: Boolean, hapticsEnabled: Boolean) {
        if (hapticsEnabled) vibrate(85L)
        if (soundEnabled) playTone(ToneGenerator.TONE_PROP_BEEP2, 110)
    }

    fun signalStop(soundEnabled: Boolean, hapticsEnabled: Boolean) {
        if (hapticsEnabled) vibrate(60L)
        if (soundEnabled) playTone(ToneGenerator.TONE_PROP_NACK, 90)
    }

    private fun vibrate(durationMs: Long) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(durationMs)
                }
            }
        }
    }

    private fun playTone(toneType: Int, durationMs: Int) {
        runCatching {
            val generator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45)
            generator.startTone(toneType, durationMs)
            generator.release()
        }
    }
}
