package com.example.platform

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Lightweight optional audio & haptic cue helper.
 * Respects user volume level (0..100) and releases ToneGenerator after tone playback finishes.
 */
class FeedbackManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeGenerator: ToneGenerator? = null
    private var lastVolume: Int = -1

    fun signalAction(soundEnabled: Boolean, volume: Int, hapticsEnabled: Boolean, durationMs: Long = 35L) {
        if (hapticsEnabled) vibrate(durationMs)
        if (soundEnabled && volume > 0) playTone(ToneGenerator.TONE_PROP_BEEP, volume, 60)
    }

    fun signalWarning(soundEnabled: Boolean, volume: Int, hapticsEnabled: Boolean) {
        if (hapticsEnabled) vibrate(85L)
        if (soundEnabled && volume > 0) playTone(ToneGenerator.TONE_PROP_BEEP2, volume, 120)
    }

    fun signalStop(soundEnabled: Boolean, volume: Int, hapticsEnabled: Boolean) {
        if (hapticsEnabled) vibrate(60L)
        if (soundEnabled && volume > 0) playTone(ToneGenerator.TONE_PROP_NACK, volume, 100)
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { activeGenerator?.release() }
        activeGenerator = null
        lastVolume = -1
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

    private fun playTone(toneType: Int, volume: Int, durationMs: Int) {
        val safeVol = volume.coerceIn(1, 100)
        runCatching {
            if (activeGenerator == null || lastVolume != safeVol) {
                activeGenerator?.release()
                activeGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, safeVol)
                lastVolume = safeVol
            }
            activeGenerator?.startTone(toneType, durationMs)
            mainHandler.removeCallbacksAndMessages(null)
            mainHandler.postDelayed({
                runCatching {
                    activeGenerator?.release()
                    activeGenerator = null
                    lastVolume = -1
                }
            }, durationMs + 120L)
        }
    }
}
