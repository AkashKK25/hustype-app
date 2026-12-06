package app.hushtype.keyboard.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import app.hushtype.keyboard.settings.Prefs

/**
 * Colors of the keyboard. Built in code (not from XML theme attributes) because an input method
 * is drawn with the host app's context, where theme attributes of this app are not guaranteed.
 */
class Palette(
    val background: Int,
    val key: Int,
    val keyPressed: Int,
    val keyText: Int,
    val special: Int,
    val specialPressed: Int,
    val accent: Int,
    val onAccent: Int,
    val accentContainer: Int,
    val hint: Int,
    val error: Int,
    val dark: Boolean,
) {
    companion object {
        private val BRAND = Color.parseColor("#4F5BD5")

        fun resolve(context: Context, prefs: Prefs = Prefs.get(context)): Palette {
            val systemDark =
                (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            val dark = when (prefs.theme) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }
            val dynamic = prefs.theme == "dynamic" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            return if (dynamic) dynamic(context, systemDark) else brand(dark)
        }

        private fun brand(dark: Boolean): Palette =
            if (dark) {
                Palette(
                    background = Color.parseColor("#14151A"),
                    key = Color.parseColor("#2A2C35"),
                    keyPressed = Color.parseColor("#3C3F4B"),
                    keyText = Color.parseColor("#E8E9F0"),
                    special = Color.parseColor("#1F2027"),
                    specialPressed = Color.parseColor("#33353F"),
                    accent = Color.parseColor("#9AA4FF"),
                    onAccent = Color.parseColor("#0E1240"),
                    accentContainer = Color.parseColor("#2B3070"),
                    hint = Color.parseColor("#9A9DAE"),
                    error = Color.parseColor("#FF8A80"),
                    dark = true,
                )
            } else {
                Palette(
                    background = Color.parseColor("#E9EAF2"),
                    key = Color.WHITE,
                    keyPressed = Color.parseColor("#D3D6E8"),
                    keyText = Color.parseColor("#1B1C24"),
                    special = Color.parseColor("#D8DAE8"),
                    specialPressed = Color.parseColor("#C3C7DD"),
                    accent = BRAND,
                    onAccent = Color.WHITE,
                    accentContainer = Color.parseColor("#DDE0FF"),
                    hint = Color.parseColor("#5F6272"),
                    error = Color.parseColor("#BA1A1A"),
                    dark = false,
                )
            }

        /** Material You: colors taken from the wallpaper through the system accent/neutral palettes. */
        private fun dynamic(context: Context, dark: Boolean): Palette {
            fun c(id: Int): Int = context.getColor(id)
            return try {
                if (dark) {
                    Palette(
                        background = c(android.R.color.system_neutral1_900),
                        key = c(android.R.color.system_neutral1_800),
                        keyPressed = c(android.R.color.system_neutral1_700),
                        keyText = c(android.R.color.system_neutral1_50),
                        special = c(android.R.color.system_neutral2_800),
                        specialPressed = c(android.R.color.system_neutral2_700),
                        accent = c(android.R.color.system_accent1_200),
                        onAccent = c(android.R.color.system_accent1_800),
                        accentContainer = c(android.R.color.system_accent1_700),
                        hint = c(android.R.color.system_neutral2_300),
                        error = Color.parseColor("#FF8A80"),
                        dark = true,
                    )
                } else {
                    Palette(
                        background = c(android.R.color.system_neutral1_100),
                        key = c(android.R.color.system_neutral1_0),
                        keyPressed = c(android.R.color.system_neutral1_200),
                        keyText = c(android.R.color.system_neutral1_900),
                        special = c(android.R.color.system_neutral2_200),
                        specialPressed = c(android.R.color.system_neutral2_300),
                        accent = c(android.R.color.system_accent1_600),
                        onAccent = c(android.R.color.system_accent1_0),
                        accentContainer = c(android.R.color.system_accent1_100),
                        hint = c(android.R.color.system_neutral2_600),
                        error = Color.parseColor("#BA1A1A"),
                        dark = false,
                    )
                }
            } catch (_: Exception) {
                brand(dark)
            }
        }
    }
}
