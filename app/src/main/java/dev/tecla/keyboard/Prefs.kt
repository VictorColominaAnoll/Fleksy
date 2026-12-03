package dev.tecla.keyboard

import android.content.Context
import dev.tecla.engine.Language

enum class KeyboardSize(val rowHeightDp: Int, val label: String) {
    SMALL(54, "Pequeño"), MEDIUM(62, "Mediano"), LARGE(70, "Grande")
}

/** User settings, stored in SharedPreferences. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("tecla", Context.MODE_PRIVATE)

    var vibrate: Boolean
        get() = sp.getBoolean("vibrate", true)
        set(v) = sp.edit().putBoolean("vibrate", v).apply()

    var sound: Boolean
        get() = sp.getBoolean("sound", false)
        set(v) = sp.edit().putBoolean("sound", v).apply()

    var autocorrect: Boolean
        get() = sp.getBoolean("autocorrect", true)
        set(v) = sp.edit().putBoolean("autocorrect", v).apply()

    var autoCapitalize: Boolean
        get() = sp.getBoolean("auto_cap", true)
        set(v) = sp.edit().putBoolean("auto_cap", v).apply()

    var size: KeyboardSize
        get() = KeyboardSize.entries.firstOrNull { it.name == sp.getString("size", null) } ?: KeyboardSize.MEDIUM
        set(v) = sp.edit().putString("size", v.name).apply()

    var theme: ThemeMode
        get() = ThemeMode.entries.firstOrNull { it.name == sp.getString("theme", null) } ?: ThemeMode.LIGHT
        set(v) = sp.edit().putString("theme", v.name).apply()

    var language: Language
        get() = Language.fromCode(sp.getString("language", null)).takeIf { it in enabledLanguages } ?: enabledLanguages.first()
        set(v) = sp.edit().putString("language", v.code).apply()

    fun isLanguageEnabled(language: Language): Boolean = sp.getBoolean("lang_${language.code}", true)

    fun setLanguageEnabled(language: Language, enabled: Boolean) =
        sp.edit().putBoolean("lang_${language.code}", enabled).apply()

    val enabledLanguages: List<Language>
        get() = Language.entries.filter { isLanguageEnabled(it) }.ifEmpty { listOf(Language.ES) }

    fun nextLanguage(current: Language): Language = shiftLanguage(current, +1)

    fun previousLanguage(current: Language): Language = shiftLanguage(current, -1)

    private fun shiftLanguage(current: Language, delta: Int): Language {
        val list = enabledLanguages
        val i = list.indexOf(current).coerceAtLeast(0)
        return list[(i + delta + list.size) % list.size]
    }
}
