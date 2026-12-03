package dev.tecla.engine

/** A touch on the keyboard. Coordinates are in key units (x) and row units (y); [char] is the key that was hit. */
data class Tap(val x: Float, val y: Float, val char: Char)

data class Candidate(val word: String, val score: Float)

data class DecodeResult(
    /** Exactly what was typed (the letters of the keys that were hit). */
    val verbatim: String,
    /** Dictionary words, best first. May or may not contain [verbatim]. */
    val candidates: List<Candidate>,
    /** The word that should replace [verbatim] when the user presses space, or null to keep it. */
    val autoCorrection: String?,
) {
    /** Suggestions in the order the user cycles through them: the correction (if any) first, then the rest. */
    val ordered: List<String>
        get() {
            val out = LinkedHashSet<String>()
            autoCorrection?.let { out += it }
            if (autoCorrection == null) out += verbatim
            candidates.forEach { out += it.word }
            out += verbatim
            return out.toList()
        }
}

/**
 * Probabilistic decoder ("fat finger" correction): it combines a spatial model, which measures how
 * well the taps fit the keys of each word, with a language model (word frequencies). The search
 * is a beam search over the dictionary trie, so it never scores words that cannot fit.
 */
class Decoder(
    private val layout: KeyboardLayout,
    private val sigmaX: Float = 0.5f,
    private val sigmaY: Float = 0.45f,
    private val languageWeight: Float = 0.65f,
    private val editPenalty: Float = 5.5f,
    private val maxEdits: Int = 1,
    private val beamWidth: Int = 400,
    /** How much better (in score) a correction must be than the verbatim word to auto-replace it. */
    private val correctionMargin: Float = 1.2f,
) {

    private class State(val node: TrieNode, val score: Float, val edits: Int)

    /** log of the (unnormalised) Gaussian probability that [tap] was meant for letter [c]. */
    fun spatialScore(tap: Tap, c: Char): Float? {
        val (cx, cy) = layout.centerOf(c) ?: return null
        val dx = (tap.x - cx) / sigmaX
        val dy = (tap.y - cy) / sigmaY
        return -(dx * dx + dy * dy) / 2f
    }

    fun decode(taps: List<Tap>, lexicon: Lexicon, maxResults: Int = 6): DecodeResult {
        val verbatim = taps.map { it.char }.joinToString("")
        if (taps.isEmpty()) return DecodeResult("", emptyList(), null)

        var beam = listOf(State(lexicon.root, 0f, 0))
        for (tap in taps) {
            val next = ArrayList<State>(beamWidth * 4)
            val withOmissions = beam + omissions(beam)
            for (s in withOmissions) {
                val node = s.node
                for (i in node.keys.indices) {
                    val sp = spatialScore(tap, node.keys[i]) ?: continue
                    if (sp < -10f) continue // way too far from this key
                    next += State(node.children[i]!!, s.score + sp, s.edits)
                }
                // The tap was a mistake (extra letter).
                if (s.edits < maxEdits) next += State(node, s.score - editPenalty, s.edits + 1)
            }
            next.sortByDescending { it.score }
            beam = if (next.size > beamWidth) next.subList(0, beamWidth) else next
        }
        // The word may be missing its last letter.
        val finals = beam + omissions(beam)

        val best = HashMap<String, Float>()
        for (s in finals) {
            val word = s.node.word ?: continue
            val score = s.score + languageWeight * lexicon.logProbability(s.node.frequency)
            if (score > (best[word] ?: Float.NEGATIVE_INFINITY)) best[word] = score
        }
        val candidates = best.entries
            .sortedByDescending { it.value }
            .take(maxResults)
            .map { Candidate(it.key, it.value) }

        return DecodeResult(verbatim, candidates, chooseCorrection(verbatim, candidates, taps, lexicon))
    }

    private fun omissions(beam: List<State>): List<State> =
        beam.filter { it.edits < maxEdits }.flatMap { s ->
            s.node.children.map { child -> State(child!!, s.score - editPenalty, s.edits + 1) }
        }

    private fun chooseCorrection(verbatim: String, candidates: List<Candidate>, taps: List<Tap>, lexicon: Lexicon): String? {
        val top = candidates.firstOrNull() ?: return null
        if (top.word == verbatim) return null
        // Don't "correct" things that are clearly not words (numbers, symbols).
        if (verbatim.any { !it.isLetter() && it != '\'' && it != '·' && it != '-' }) return null
        val verbatimNode = lexicon.find(verbatim)
        if (verbatimNode?.word != null) {
            val verbatimScore = taps.sumOf { (spatialScore(it, it.char) ?: 0f).toDouble() }.toFloat() +
                languageWeight * lexicon.logProbability(verbatimNode.frequency)
            if (top.score - verbatimScore < correctionMargin) return null
        }
        // Single letters are only corrected if they are not words themselves (handled above).
        return top.word
    }
}
