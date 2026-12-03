package dev.tecla.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DecoderTest {

    private val es = Layouts.letters(Language.ES)
    private val en = Layouts.letters(Language.EN)

    private val esLexicon = Lexicon.of(
        "hola" to 50_000, "gola" to 20, "como" to 90_000, "cómo" to 40_000, "casa" to 30_000,
        "cada" to 25_000, "canción" to 8_000, "que" to 200_000, "qué" to 80_000, "de" to 300_000,
        "la" to 250_000, "el" to 240_000, "mañana" to 12_000, "manzana" to 2_000, "gracias" to 30_000,
        "a" to 200_000, "y" to 180_000, "o" to 60_000,
    )
    private val enLexicon = Lexicon.of(
        "hello" to 50_000, "help" to 30_000, "the" to 500_000, "they" to 80_000, "keyboard" to 3_000,
        "i" to 400_000, "a" to 450_000, "jelly" to 1_000,
    )

    /** Taps at the center of each key of [letters], optionally nudged by (dx, dy). */
    private fun taps(layout: KeyboardLayout, letters: String, dx: Float = 0f, dy: Float = 0f): List<Tap> =
        letters.map { ch ->
            val (x, y) = layout.centerOf(ch)!!
            Tap(x + dx, y + dy, ch)
        }

    private fun decode(layout: KeyboardLayout, lexicon: Lexicon, typed: String) =
        Decoder(layout).decode(taps(layout, typed), lexicon)

    @Test fun `correct word is kept`() {
        val r = decode(es, esLexicon, "hola")
        assertNull(r.autoCorrection)
        assertEquals("hola", r.ordered.first())
    }

    @Test fun `neighbour key typo is corrected`() {
        assertEquals("hola", decode(es, esLexicon, "hpla").autoCorrection)
        assertEquals("gracias", decode(es, esLexicon, "grsciad").autoCorrection)
        assertEquals("hello", decode(en, enLexicon, "hrllo").autoCorrection)
    }

    @Test fun `accents are added`() {
        assertEquals("canción", decode(es, esLexicon, "cancion").autoCorrection)
    }

    @Test fun `missing letter is corrected`() {
        assertEquals("gracias", decode(es, esLexicon, "gracas").autoCorrection)
    }

    @Test fun `extra letter is corrected`() {
        assertEquals("keyboard", decode(en, enLexicon, "keybaoard").autoCorrection)
    }

    @Test fun `rare dictionary word that was typed exactly is kept`() {
        // "jelly" is in the dictionary and was typed perfectly: do not change it.
        assertNull(decode(en, enLexicon, "jelly").autoCorrection)
    }

    @Test fun `sloppy taps between keys still decode`() {
        // Every tap is 0.35 keys to the right of the intended key.
        val r = Decoder(es).decode(taps(es, "mañana", dx = 0.35f), esLexicon)
        assertEquals("mañana", r.ordered.first())
    }

    @Test fun `suggestions list contains verbatim for undo`() {
        val r = decode(es, esLexicon, "hpla")
        assertTrue("hpla" in r.ordered)
    }

    @Test fun `numbers are never corrected`() {
        val layout = Layouts.symbols()
        val t = "123".map { ch -> layout.placedKeys.first { it.key.output == ch.toString() }.let { Tap(it.centerX, it.centerY, ch) } }
        assertNull(Decoder(es).decode(t, esLexicon).autoCorrection)
    }

    @Test fun `match case`() {
        assertEquals("Hola", TextUtil.matchCase("hola", "Hpla"))
        assertEquals("HOLA", TextUtil.matchCase("hola", "HPLA"))
        assertEquals("canción", TextUtil.matchCase("canción", "cancion"))
    }
}
