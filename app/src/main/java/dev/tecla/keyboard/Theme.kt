package dev.tecla.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

enum class ThemeMode(val label: String) { LIGHT("Claro"), DARK("Oscuro"), SYSTEM("Como el sistema") }

/**
 * Keyboard colors. The light theme copies Fleksy: white background, no key shapes, a light grey
 * band behind every other row, dark indigo letters and a turquoise bubble on the pressed key.
 */
data class KeyboardTheme(
    val background: Int,
    /** Light band behind the 2nd row and the space bar. */
    val band: Int,
    val text: Int,
    /** Inactive things: other languages, shift off, delete key. */
    val secondaryText: Int,
    /** Bubble behind the pressed key. */
    val bubble: Int,
    /** Suggestion pills and the long-press popup. */
    val pill: Int,
    val accent: Int,
) {
    companion object {
        private val LIGHT = KeyboardTheme(
            background = Color.parseColor("#FFFFFF"),
            band = Color.parseColor("#F7F7FA"),
            text = Color.parseColor("#2E2A5C"),
            secondaryText = Color.parseColor("#A9A7C0"),
            bubble = Color.parseColor("#CFEFEC"),
            pill = Color.parseColor("#E3E3EC"),
            accent = Color.parseColor("#2E2A5C"),
        )
        private val DARK = KeyboardTheme(
            background = Color.parseColor("#1C1B22"),
            band = Color.parseColor("#25242C"),
            text = Color.parseColor("#ECEBF5"),
            secondaryText = Color.parseColor("#7E7C93"),
            bubble = Color.parseColor("#2C5B58"),
            pill = Color.parseColor("#363540"),
            accent = Color.parseColor("#ECEBF5"),
        )

        fun from(context: Context, mode: ThemeMode): KeyboardTheme = when (mode) {
            ThemeMode.LIGHT -> LIGHT
            ThemeMode.DARK -> DARK
            ThemeMode.SYSTEM -> {
                val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                if (night == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
            }
        }
    }
}

enum class ShiftState { OFF, ONCE, LOCKED }
