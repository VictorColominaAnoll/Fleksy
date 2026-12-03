package dev.tecla.engine

import java.text.Normalizer

object TextUtil {
    private val cache = HashMap<Char, Char>()

    /** 'é' -> 'e', 'ç' -> 'c', 'ñ' -> 'n'. Other characters are returned unchanged (lowercased). */
    fun baseLetter(c: Char): Char {
        val lower = c.lowercaseChar()
        return synchronized(cache) {
            cache.getOrPut(lower) {
                Normalizer.normalize(lower.toString(), Normalizer.Form.NFD).firstOrNull() ?: lower
            }
        }
    }

    /** Applies the capitalization pattern of [typed] (e.g. "Hola", "HOLA") to [word]. */
    fun matchCase(word: String, typed: String): String {
        if (typed.isEmpty() || word.isEmpty()) return word
        val letters = typed.filter { it.isLetter() }
        return when {
            letters.length > 1 && letters.all { it.isUpperCase() } -> word.uppercase()
            typed[0].isUpperCase() -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }
    }
}
