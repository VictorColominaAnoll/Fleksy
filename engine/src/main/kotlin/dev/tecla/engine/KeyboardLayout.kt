package dev.tecla.engine

/** Languages supported by the keyboard. */
enum class Language(val code: String, val displayName: String, val shortLabel: String) {
    ES("es", "Español", "ES"),
    CA("ca", "Català", "CA"),
    EN("en", "English", "EN");

    fun next(): Language = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromCode(code: String?): Language = entries.firstOrNull { it.code == code } ?: ES
    }
}

enum class KeyType {
    CHAR, SHIFT, DELETE, SPACE, ENTER,
    /** Go to the letters page. */
    LETTERS,
    /** Go to the first symbols page (digits). */
    SYMBOLS,
    /** Go to the second symbols page. */
    MORE_SYMBOLS,
    EMOJI, VOICE,
}

/**
 * A single key. [width] is measured in "key units": a normal letter key is 1.0 wide and
 * a full row is [KeyboardLayout.columns] units wide.
 */
data class Key(
    val type: KeyType,
    val label: String,
    val output: String = label,
    val width: Float = 1f,
    val alternates: List<String> = emptyList(),
)

data class Row(val keys: List<Key>) {
    val totalWidth: Float get() = keys.sumOf { it.width.toDouble() }.toFloat()
}

/** Geometry of a key once placed, in key units (x) and row units (y). */
data class PlacedKey(val key: Key, val left: Float, val top: Float, val width: Float, val height: Float = 1f) {
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f
    fun contains(x: Float, y: Float): Boolean = x >= left && x < left + width && y >= top && y < top + height
}

class KeyboardLayout(val rows: List<Row>, val columns: Float = 10f) {

    /** Keys with their positions. Rows narrower than [columns] are centered (like row 2 of QWERTY). */
    val placedKeys: List<PlacedKey> = buildList {
        rows.forEachIndexed { rowIndex, row ->
            var x = (columns - row.totalWidth) / 2f
            for (key in row.keys) {
                add(PlacedKey(key, x, rowIndex.toFloat(), key.width))
                x += key.width
            }
        }
    }

    val rowCount: Int get() = rows.size

    /** Center of the key that produces the given (lowercase) letter, or null if there is none. */
    private val letterCenters: Map<Char, Pair<Float, Float>> = buildMap {
        for (pk in placedKeys) {
            if (pk.key.type == KeyType.CHAR && pk.key.output.length == 1) {
                put(pk.key.output[0].lowercaseChar(), pk.centerX to pk.centerY)
            }
        }
    }

    fun centerOf(c: Char): Pair<Float, Float>? = letterCenters[c] ?: letterCenters[TextUtil.baseLetter(c)]

    /** Key under a point, falling back to the nearest key when the point is in a gap. */
    fun keyAt(x: Float, y: Float): PlacedKey? =
        placedKeys.firstOrNull { it.contains(x, y) }
            ?: placedKeys.minByOrNull { val dx = it.centerX - x; val dy = it.centerY - y; dx * dx + dy * dy }
}

/**
 * Layout definitions, copied from the Fleksy layout: letters fill the whole width (a row with
 * fewer keys gets wider keys), shift and delete are as wide as a letter, and the bottom row is
 * 123 / emoji / space / . / enter. Kept in data so it is easy to tweak.
 */
object Layouts {

    private fun c(ch: String, alts: List<String> = emptyList(), width: Float = 1f) =
        Key(KeyType.CHAR, ch, ch, width, alts)

    private val vowelAlternates = mapOf(
        "a" to listOf("á", "à", "ä", "â", "ª"),
        "e" to listOf("é", "è", "ë", "ê", "€"),
        "i" to listOf("í", "ì", "ï", "î"),
        "o" to listOf("ó", "ò", "ö", "ô", "º"),
        "u" to listOf("ú", "ù", "ü", "û"),
    )

    private fun alternatesFor(letter: String, language: Language): List<String> {
        val base = vowelAlternates[letter].orEmpty().toMutableList()
        when (letter) {
            "n" -> base += "ñ"
            "c" -> base += "ç"
            "l" -> base += "l·l"
            "s" -> base += "ß"
        }
        // Put the most useful accents first for each language.
        val preferred = when (language) {
            Language.ES -> listOf("á", "é", "í", "ó", "ú", "ü", "ñ")
            Language.CA -> listOf("à", "è", "é", "í", "ï", "ò", "ó", "ú", "ü", "ç", "l·l")
            Language.EN -> emptyList()
        }
        return base.sortedBy { val i = preferred.indexOf(it); if (i < 0) Int.MAX_VALUE else i }
    }

    /** Makes every key of the row the same width so the row fills [columns]. */
    private fun fill(keys: List<Key>, columns: Float = 10f): Row {
        val w = columns / keys.size
        return Row(keys.map { it.copy(width = w) })
    }

    private val periodAlternates = listOf(",", "?", "!", "'", "\"", ":", ";", "-", "…", "@")

    private fun bottomRow(second: Key, switchKey: Key) = Row(
        listOf(
            switchKey.copy(width = 1.3f),
            second.copy(width = 1.2f),
            Key(KeyType.SPACE, " ", " ", width = 5f),
            c(".", periodAlternates, width = 1.2f),
            Key(KeyType.ENTER, "⏎", "\n", width = 1.3f),
        )
    )

    private val shiftKey = Key(KeyType.SHIFT, "⇧")
    private val deleteKey = Key(KeyType.DELETE, "⌫")

    fun letters(language: Language): KeyboardLayout {
        fun row(s: String) = s.map { ch -> c(ch.toString(), alternatesFor(ch.toString(), language)) }
        val row2 = row("asdfghjkl") + if (language == Language.ES) listOf(c("ñ")) else emptyList()
        return KeyboardLayout(
            listOf(
                fill(row("qwertyuiop")),
                fill(row2),
                fill(listOf(shiftKey) + row("zxcvbnm") + listOf(deleteKey)),
                bottomRow(Key(KeyType.EMOJI, "☺"), Key(KeyType.SYMBOLS, "123")),
            )
        )
    }

    /** First symbols page: digits. */
    fun symbols(): KeyboardLayout {
        fun row(s: String) = s.map { c(it.toString()) }
        val digits = "1234567890".map { ch ->
            c(ch.toString(), when (ch) { '1' -> listOf("¹", "½"); '2' -> listOf("²"); '3' -> listOf("³"); '0' -> listOf("°"); else -> emptyList() })
        }
        return KeyboardLayout(
            listOf(
                fill(digits),
                fill(row("&/:;()-+") + listOf(c("€", listOf("$", "£", "¥", "¢")))),
                fill(listOf(Key(KeyType.MORE_SYMBOLS, "=\\<")) + row(".,?¿!¡\"#@") + listOf(deleteKey)),
                bottomRow(Key(KeyType.VOICE, "🎤"), Key(KeyType.LETTERS, "abc")),
            )
        )
    }

    /** Second symbols page. */
    fun moreSymbols(): KeyboardLayout {
        fun row(s: String) = s.map { c(it.toString()) }
        return KeyboardLayout(
            listOf(
                fill(row("~%={}<>^")),
                fill(row("|\\_[]\$£¥")),
                fill(listOf(Key(KeyType.SYMBOLS, "123")) + row(".,?*':;·") + listOf(deleteKey)),
                bottomRow(Key(KeyType.VOICE, "🎤"), Key(KeyType.LETTERS, "abc")),
            )
        )
    }

    private val emojis = listOf(
        "😂", "❤️", "😍", "🤣", "😊", "🙏", "👍", "😭",
        "😘", "🥰", "😅", "😁", "😉", "🤔", "🙄", "😎",
        "👏", "🔥", "🎉", "💪", "👌", "😢", "😡", "🤗",
    )

    fun emoji(): KeyboardLayout = KeyboardLayout(
        emojis.chunked(8).map { fill(it.map { e -> c(e) }) } + Row(
            listOf(
                Key(KeyType.LETTERS, "abc", width = 1.3f),
                Key(KeyType.SPACE, " ", " ", width = 6.2f),
                deleteKey.copy(width = 1.2f),
                Key(KeyType.ENTER, "⏎", "\n", width = 1.3f),
            )
        )
    )
}
