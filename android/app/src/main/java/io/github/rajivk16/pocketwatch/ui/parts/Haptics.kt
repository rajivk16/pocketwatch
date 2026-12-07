package io.github.rajivk16.pocketwatch.ui.parts

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import io.github.rajivk16.pocketwatch.AppGraph
import io.github.rajivk16.pocketwatch.core.HapticPlan
import io.github.rajivk16.pocketwatch.core.HapticPlan.Effect
import io.github.rajivk16.pocketwatch.core.HapticPlan.Feel

/**
 * Plays [HapticPlan] feels. Composed primitives go to the vibrator with touch attributes (Android 13+ applies
 * the system's touch-feedback intensity to them); everything else goes through [View.performHapticFeedback],
 * which honours the system setting by itself. The app's own switch and the system's "touch feedback" switch
 * both turn everything off. Never throws: a phone without a motor simply stays still.
 */
class Haptics(private val view: View, private val vibrator: Vibrator?, private val appOn: () -> Boolean) {
    private val primitives: Set<Int> = supported(vibrator)

    private fun supported(v: Vibrator?): Set<Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || v == null || !v.hasVibrator()) return emptySet()
        return HapticPlan.ALL_PRIMITIVES.filter { runCatching { v.areAllPrimitivesSupported(it) }.getOrDefault(false) }.toSet()
    }

    /**
     * Android 13+ applies the touch-feedback setting to [VibrationAttributes.USAGE_TOUCH] vibrations itself;
     * before that the composed path has to read the setting (deprecated only because it moved into attributes).
     */
    @Suppress("DEPRECATION")
    private fun systemOn(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ||
        runCatching { Settings.System.getInt(view.context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0 }
            .getOrDefault(true)

    fun play(feel: Feel) {
        val effect = HapticPlan.of(feel, appOn() && systemOn(), primitives, Build.VERSION.SDK_INT)
        runCatching {
            when (effect) {
                is Effect.Primitives -> compose(effect)
                is Effect.Constant -> view.performHapticFeedback(effect.id)
                Effect.None -> Unit
            }
        }
    }

    private fun compose(effect: Effect.Primitives) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || vibrator == null) return
        val c = VibrationEffect.startComposition()
        effect.steps.forEach { c.addPrimitive(it.primitive, it.scale, it.delayMs) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(c.compose(), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            vibrator.vibrate(c.compose())
        }
    }

    companion object {
        fun vibratorOf(context: Context): Vibrator? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }
}

/** The screen's [Haptics], following the app's haptics switch. */
@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    val context = LocalContext.current
    return remember(view) {
        val settings = if (view.isInEditMode) null else AppGraph.from(context).settings
        Haptics(view, Haptics.vibratorOf(context)) { settings?.haptics ?: false }
    }
}
