package app.hushtype.keyboard.util

import java.util.Locale

object Format {
    /** 1_048_576 -> "1 MB", 1_610_612_736 -> "1.5 GB". */
    fun bytes(value: Long): String {
        val kb = 1024.0
        val mb = kb * 1024
        val gb = mb * 1024
        val v = value.toDouble()
        return when {
            v >= gb -> String.format(Locale.US, "%.1f GB", v / gb)
            v >= mb -> String.format(Locale.US, "%d MB", Math.round(v / mb))
            v >= kb -> String.format(Locale.US, "%d KB", Math.round(v / kb))
            else -> "$value B"
        }
    }

    fun ramGb(mb: Int): String = String.format(Locale.US, "%.0f GB", mb / 1000.0)
}
