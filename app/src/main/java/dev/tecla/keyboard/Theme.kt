package dev.tecla.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** Keyboard colors. Follows the system light/dark mode. */
data class KeyboardTheme(
    val background: Int,
    val key: Int,
    val specialKey: Int,
    val pressedKey: Int,
    val text: Int,
    val secondaryText: Int,
    val accent: Int,
    val popup: Int,
) {
    companion object {
        private val DARK = KeyboardTheme(
            background = Color.parseColor("#1B1B1F"),
            key = Color.parseColor("#3A3A40"),
            specialKey = Color.parseColor("#2A2A2F"),
            pressedKey = Color.parseColor("#55555D"),
            text = Color.parseColor("#F2F2F2"),
            secondaryText = Color.parseColor("#A0A0A8"),
            accent = Color.parseColor("#4FC3F7"),
            popup = Color.parseColor("#4A4A52"),
        )
        private val LIGHT = KeyboardTheme(
            background = Color.parseColor("#E4E5EA"),
            key = Color.parseColor("#FFFFFF"),
            specialKey = Color.parseColor("#C9CBD3"),
            pressedKey = Color.parseColor("#B0B3BD"),
            text = Color.parseColor("#1B1B1F"),
            secondaryText = Color.parseColor("#5F6068"),
            accent = Color.parseColor("#0277BD"),
            popup = Color.parseColor("#FFFFFF"),
        )

        fun from(context: Context): KeyboardTheme {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return if (night == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
        }
    }
}

enum class ShiftState { OFF, ONCE, LOCKED }
