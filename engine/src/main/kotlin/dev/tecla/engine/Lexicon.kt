package dev.tecla.engine

import java.io.BufferedReader
import kotlin.math.ln

/** Trie node with compact child arrays (lots of nodes, so avoid one HashMap per node). */
class TrieNode {
    var keys: CharArray = EMPTY_KEYS
        private set
    var children: Array<TrieNode?> = EMPTY_CHILDREN
        private set

    /** Frequency of the word ending here, 0 if no word ends here. */
    var frequency: Int = 0

    /** The word ending here (null if this node is only a prefix). */
    var word: String? = null

    fun child(c: Char): TrieNode? {
        for (i in keys.indices) if (keys[i] == c) return children[i]
        return null
    }

    fun getOrAddChild(c: Char): TrieNode {
        child(c)?.let { return it }
        val node = TrieNode()
        keys = keys.copyOf(keys.size + 1).also { it[keys.size] = c }
        children = children.copyOf(children.size + 1).also { it[children.size] = node }
        return node
    }

    companion object {
        private val EMPTY_KEYS = CharArray(0)
        private val EMPTY_CHILDREN = arrayOfNulls<TrieNode>(0)
    }
}

/**
 * Word list with frequencies. Words are stored in lowercase.
 *
 * The text format is one entry per line: `word<TAB or SPACE>frequency`.
 */
class Lexicon {
    val root = TrieNode()
    var size = 0
        private set
    var maxFrequency = 1
        private set

    fun add(word: String, frequency: Int) {
        val w = word.lowercase().trim()
        if (w.isEmpty()) return
        var node = root
        for (ch in w) node = node.getOrAddChild(ch)
        if (node.word == null) size++
        node.word = w
        node.frequency = maxOf(node.frequency, frequency, 1)
        if (node.frequency > maxFrequency) maxFrequency = node.frequency
    }

    /** Increases the frequency of a word (adding it if missing). Used to learn from the user. */
    fun boost(word: String, amount: Int) {
        val node = find(word)
        if (node?.word != null) {
            node.frequency += amount
            if (node.frequency > maxFrequency) maxFrequency = node.frequency
        } else {
            add(word, amount)
        }
    }

    fun find(word: String): TrieNode? {
        var node = root
        for (ch in word.lowercase()) node = node.child(ch) ?: return null
        return node
    }

    fun contains(word: String): Boolean = find(word)?.word != null

    fun frequency(word: String): Int = find(word)?.takeIf { it.word != null }?.frequency ?: 0

    /** log(P(word)) relative to the most frequent word; 0 for the top word, negative otherwise. */
    fun logProbability(frequency: Int): Float =
        (ln(frequency.toDouble() + 1.0) - ln(maxFrequency.toDouble() + 1.0)).toFloat()

    companion object {
        fun read(reader: BufferedReader): Lexicon {
            val lexicon = Lexicon()
            reader.useLines { lines ->
                for (line in lines) {
                    if (line.isBlank() || line.startsWith("#")) continue
                    val parts = line.trim().split('\t', ' ')
                    val freq = parts.getOrNull(1)?.toIntOrNull() ?: 1
                    lexicon.add(parts[0], freq)
                }
            }
            return lexicon
        }

        fun of(vararg entries: Pair<String, Int>): Lexicon =
            Lexicon().apply { entries.forEach { (w, f) -> add(w, f) } }
    }
}
