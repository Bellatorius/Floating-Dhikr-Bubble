package com.dhikr.bubble

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

object Haptics {
    private fun vibrator(ctx: Context): Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

    /**
     * Vibrates for a tap (pattern == null) or with a pattern.
     * Uses the ALARM usage: Android silently drops "touch" vibrations from apps that are not on
     * screen, and when the phone's touch-vibration setting is off. Alarm vibrations always play.
     */
    fun vibrate(ctx: Context, pattern: LongArray?) {
        if (!Prefs.vibrate(ctx)) return
        val vib = vibrator(ctx)
        if (!vib.hasVibrator()) return
        val strength = Prefs.vibrationStrength(ctx)
        val ms = longArrayOf(25, 45, 80)[strength]
        val amp = if (vib.hasAmplitudeControl()) intArrayOf(140, 210, 255)[strength] else VibrationEffect.DEFAULT_AMPLITUDE
        val effect = if (pattern == null) VibrationEffect.createOneShot(ms, amp)
        else VibrationEffect.createWaveform(pattern, -1)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                vib.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, attrs)
            }
        } catch (_: Exception) {
            try { vib.vibrate(effect) } catch (_: Exception) {}
        }
    }
}
