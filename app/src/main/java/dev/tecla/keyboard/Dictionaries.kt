package dev.tecla.keyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.tecla.engine.Language
import dev.tecla.engine.Lexicon
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Loads the dictionaries in the background and keeps track of what the user has taught the keyboard.
 *
 * User data lives in files/user_<lang>.txt as `word<TAB>uses<TAB>isNewWord`.
 */
class Dictionaries(private val context: Context) {

    private class UserEntry(var uses: Int, val isNew: Boolean)

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val lexicons = ConcurrentHashMap<Language, Lexicon>()
    private val userData = ConcurrentHashMap<Language, MutableMap<String, UserEntry>>()
    private val loading = HashSet<Language>()
    private val dirty = HashSet<Language>()

    fun get(language: Language): Lexicon? = lexicons[language]

    /** Loads [language] if needed and runs [onLoaded] on the main thread once it is available. */
    fun load(language: Language, onLoaded: () -> Unit) {
        if (lexicons.containsKey(language)) { onLoaded(); return }
        if (!loading.add(language)) return
        executor.execute {
            try {
                val lexicon = context.assets.open("dict/${language.code}.txt").bufferedReader().use { Lexicon.read(it) }
                val user = readUserFile(language)
                for ((word, entry) in user) applyUserEntry(lexicon, word, entry)
                userData[language] = user
                lexicons[language] = lexicon
                main.post { loading.remove(language); onLoaded() }
            } catch (e: Exception) {
                Log.e(TAG, "Could not load dictionary for ${language.code}", e)
                main.post { loading.remove(language) }
            }
        }
    }

    private fun unit(lexicon: Lexicon) = maxOf(1, lexicon.maxFrequency / 20_000)

    private fun applyUserEntry(lexicon: Lexicon, word: String, entry: UserEntry) {
        val unit = unit(lexicon)
        val amount = (if (entry.isNew) NEW_WORD_BOOST else 0) * unit + entry.uses * USE_BOOST * unit
        lexicon.boost(word, amount)
    }

    /** The user used a dictionary word: make it a bit more likely in the future. */
    fun recordUse(language: Language, word: String) {
        val lexicon = lexicons[language] ?: return
        val w = word.lowercase()
        if (!lexicon.contains(w)) return
        val map = userData.getOrPut(language) { HashMap() }
        val entry = map.getOrPut(w) { UserEntry(0, false) }
        entry.uses++
        lexicon.boost(w, USE_BOOST * unit(lexicon))
        dirty += language
    }

    /** Adds a word the dictionary did not know. Returns false if it was already there. */
    fun learnWord(language: Language, word: String): Boolean {
        val lexicon = lexicons[language] ?: return false
        val w = word.lowercase()
        if (lexicon.contains(w)) return false
        val map = userData.getOrPut(language) { HashMap() }
        val entry = UserEntry(1, true)
        map[w] = entry
        applyUserEntry(lexicon, w, entry)
        dirty += language
        return true
    }

    fun save() {
        val toSave = dirty.toList()
        dirty.clear()
        for (language in toSave) {
            val snapshot = userData[language]?.map { (w, e) -> "$w\t${e.uses}\t${if (e.isNew) 1 else 0}" } ?: continue
            executor.execute {
                try {
                    userFile(language).writeText(snapshot.joinToString("\n", postfix = "\n"))
                } catch (e: Exception) {
                    Log.e(TAG, "Could not save user words", e)
                }
            }
        }
    }

    private fun userFile(language: Language) = File(context.filesDir, "user_${language.code}.txt")

    private fun readUserFile(language: Language): MutableMap<String, UserEntry> {
        val map = HashMap<String, UserEntry>()
        val file = userFile(language)
        if (!file.exists()) return map
        file.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size >= 3) map[parts[0]] = UserEntry(parts[1].toIntOrNull() ?: 1, parts[2] == "1")
        }
        return map
    }

    companion object {
        private const val TAG = "TeclaDictionaries"
        private const val NEW_WORD_BOOST = 40
        private const val USE_BOOST = 3
    }
}
