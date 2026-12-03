package dev.tecla.engine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks with the real dictionaries shipped in the app (skipped if they are not found). */
class RealDictionaryTest {

    private fun lexicon(lang: String): Lexicon? {
        val file = File("../app/src/main/assets/dict/$lang.txt")
        return if (file.exists()) Lexicon.read(file.bufferedReader()) else null
    }

    private fun taps(layout: KeyboardLayout, letters: String) = letters.map { ch ->
        val (x, y) = layout.centerOf(ch)!!
        Tap(x, y, ch)
    }

    private fun correct(lang: Language, lexicon: Lexicon, typed: String): String {
        val layout = Layouts.letters(lang)
        val r = Decoder(layout).decode(taps(layout, typed), lexicon)
        return r.autoCorrection ?: r.verbatim
    }

    @Test fun spanish() {
        val lex = lexicon("es") ?: return
        val cases = mapOf(
            "hola" to "hola", "hpla" to "hola", "cancion" to "canción", "grscias" to "gracias",
            "mañana" to "mañana", "tambien" to "también", "porque" to "porque", "qie" to "que",
            "teclafo" to "teclado",
        )
        for ((typed, expected) in cases) assertEquals(expected, correct(Language.ES, lex, typed), "typed '$typed'")
    }

    @Test fun catalan() {
        val lex = lexicon("ca") ?: return
        val cases = mapOf("bon" to "bon", "gracies" to "gràcies", "aixo" to "això", "dema" to "demà", "perp" to "però")
        for ((typed, expected) in cases) assertEquals(expected, correct(Language.CA, lex, typed), "typed '$typed'")
    }

    @Test fun english() {
        val lex = lexicon("en") ?: return
        val cases = mapOf("hello" to "hello", "hrllo" to "hello", "keyboars" to "keyboard", "thw" to "the", "wprld" to "world")
        for ((typed, expected) in cases) assertEquals(expected, correct(Language.EN, lex, typed), "typed '$typed'")
    }

    @Test fun `decoding is fast`() {
        val lex = lexicon("es") ?: return
        val layout = Layouts.letters(Language.ES)
        val decoder = Decoder(layout)
        val words = listOf("hpla", "cancion", "grscias", "tambien", "esrudiante", "comunicacipn")
        repeat(3) { words.forEach { decoder.decode(taps(layout, it), lex) } } // warm-up
        val start = System.nanoTime()
        repeat(10) { words.forEach { decoder.decode(taps(layout, it), lex) } }
        val perWordMs = (System.nanoTime() - start) / 1e6 / (10 * words.size)
        println("Average decode time: %.2f ms".format(perWordMs))
        assertTrue(perWordMs < 30, "decode too slow: $perWordMs ms")
    }
}
