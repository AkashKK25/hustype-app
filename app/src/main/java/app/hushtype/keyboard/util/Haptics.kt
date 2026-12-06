package app.hushtype.keyboard.util

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.hushtype.keyboard.settings.Prefs

/** Vibration feedback for key presses. Off unless the user turns it on in Settings. */
class Haptics(context: Context) {

    private val prefs = Prefs.get(context)

    private val vibrator: Vibrator? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (_: Exception) {
        null
    }

    /** A short tick for ordinary keys. */
    fun key() = vibrate(Kind.KEY)

    /** A firmer click for starting and stopping dictation. */
    fun action() = vibrate(Kind.ACTION)

    private enum class Kind { KEY, ACTION }

    private fun vibrate(kind: Kind) {
        if (!prefs.hapticsEnabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val strength = when (prefs.hapticStrength) {
            "light" -> 0
            "strong" -> 2
            else -> 1
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effect = when {
                    kind == Kind.ACTION && strength >= 1 -> VibrationEffect.EFFECT_HEAVY_CLICK
                    kind == Kind.ACTION -> VibrationEffect.EFFECT_CLICK
                    strength == 0 -> VibrationEffect.EFFECT_TICK
                    strength == 1 -> VibrationEffect.EFFECT_CLICK
                    else -> VibrationEffect.EFFECT_HEAVY_CLICK
                }
                v.vibrate(VibrationEffect.createPredefined(effect))
            } else {
                val ms = longArrayOf(8, 14, 24)[strength] + if (kind == Kind.ACTION) 10 else 0
                val amp = intArrayOf(60, 130, 230)[strength]
                v.vibrate(
                    if (v.hasAmplitudeControl()) VibrationEffect.createOneShot(ms, amp)
                    else VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE),
                )
            }
        } catch (_: Exception) {
            // Vibration is a nicety; never let it break typing.
        }
    }
}
