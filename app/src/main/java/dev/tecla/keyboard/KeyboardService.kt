package dev.tecla.keyboard

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import dev.tecla.engine.DecodeResult
import dev.tecla.engine.Decoder
import dev.tecla.engine.Key
import dev.tecla.engine.KeyType
import dev.tecla.engine.KeyboardLayout
import dev.tecla.engine.Language
import dev.tecla.engine.Layouts
import dev.tecla.engine.PlacedKey
import dev.tecla.engine.Tap
import dev.tecla.engine.TextUtil

/**
 * The keyboard itself. Holds the word being typed and turns keys and gestures into text.
 *
 * Fleksy-style flow: type a word (taps are recorded with their exact position), then swipe
 * right or press space. The decoder picks the most likely word, which replaces what was typed.
 * Swiping down/up afterwards cycles through the other suggestions (up from the first one goes
 * back to exactly what you typed, and once more adds it to the dictionary).
 */
class KeyboardService : InputMethodService(), KeyboardView.Listener, SuggestionBar.Listener {

    private lateinit var prefs: Prefs
    private lateinit var dictionaries: Dictionaries

    private var keyboardView: KeyboardView? = null
    private var suggestionBar: SuggestionBar? = null

    private var language = Language.ES
    private enum class Mode { LETTERS, SYMBOLS, MORE_SYMBOLS, EMOJI }
    private var mode = Mode.LETTERS
    private val symbolsMode: Boolean get() = mode != Mode.LETTERS
    private var shift = ShiftState.OFF
    private var lastShiftTapTime = 0L

    private val layouts = HashMap<Language, KeyboardLayout>()
    private val decoders = HashMap<Language, Decoder>()
    private val symbolsLayout by lazy { Layouts.symbols() }
    private val moreSymbolsLayout by lazy { Layouts.moreSymbols() }
    private val emojiLayout by lazy { Layouts.emoji() }

    // The word being typed.
    private val typed = StringBuilder()
    private val taps = ArrayList<Tap>()
    /** True when the word contains something the decoder can't handle (e.g. "l·l"): commit it as is. */
    private var literal = false
    private var result: DecodeResult? = null

    /** The last committed word, so it can be swapped with swipe up/down. */
    private class LastCommit(val options: List<String>, var index: Int, val verbatim: String, var withSpace: Boolean) {
        val current: String get() = options[index]
    }
    private var lastCommit: LastCommit? = null

    /** The text ends with a space we inserted automatically after a word. */
    private var autoSpace = false

    // Settings for the current text field.
    private var correctionEnabled = true
    private var suggestionsEnabled = true
    private var learningEnabled = true
    private var autoCapEnabled = true

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        dictionaries = Dictionaries(this)
        language = prefs.language
        dictionaries.load(language) { refreshSuggestions() }
    }

    override fun onCreateInputView(): View {
        val theme = KeyboardTheme.from(this, prefs.theme)
        val bar = SuggestionBar(this, theme).also { it.listener = this }
        val keys = KeyboardView(this, theme).also { it.listener = this }
        suggestionBar = bar
        keyboardView = keys
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.background)
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(keys, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // Keep the keys clear of the system bar at the bottom (Android 15+ draws the keyboard
            // edge to edge). With gesture navigation the bar with the "hide keyboard" and "switch
            // keyboard" buttons is drawn inside the keyboard window and is reported as a caption
            // bar inset, not as a navigation bar one, so both are taken into account.
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.captionBar())
                v.setPadding(bars.left, 0, bars.right, bars.bottom)
                insets
            }
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        resetWord()
        lastCommit = null
        autoSpace = false

        val inputType = info.inputType
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val isText = cls == InputType.TYPE_CLASS_TEXT
        val isPassword = (isText && variation in PASSWORD_VARIATIONS) ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val noCorrectionField = variation in NO_CORRECTION_VARIATIONS ||
            (inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0

        suggestionsEnabled = isText && !isPassword
        correctionEnabled = prefs.autocorrect && suggestionsEnabled && !noCorrectionField
        learningEnabled = !isPassword && (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0
        autoCapEnabled = prefs.autoCapitalize && isText &&
            (inputType and (InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)) != 0
        mode = if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME) Mode.SYMBOLS else Mode.LETTERS

        if (language !in prefs.enabledLanguages) language = prefs.language
        dictionaries.load(language) { refreshSuggestions() }

        keyboardView?.apply {
            val theme = KeyboardTheme.from(this@KeyboardService, prefs.theme)
            setTheme(theme)
            suggestionBar?.setTheme(theme)
            rowHeightPx = prefs.size.rowHeightDp * resources.displayMetrics.density
            hapticsEnabled = prefs.vibrate
            soundEnabled = prefs.sound
            enterLabel = enterLabelFor(info)
            autocorrectOff = !correctionEnabled
        }
        shift = ShiftState.OFF
        applyLayout()
        updateAutoShift()
        refreshSuggestions()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        dictionaries.save()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        resetWord()
        lastCommit = null
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // The user moved the cursor away from the word being typed: leave it as it is.
        // (Updates without a composing region can be late echoes of our own edits, so they are ignored.)
        if (typed.isNotEmpty() && candidatesEnd != -1 && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            resetWord()
            currentInputConnection?.finishComposingText()
            lastCommit = null
            autoSpace = false
            refreshSuggestions()
        }
    }

    // --- Layout -----------------------------------------------------------------------------------

    private fun currentLayout(): KeyboardLayout =
        when (mode) {
            Mode.LETTERS -> layouts.getOrPut(language) { Layouts.letters(language) }
            Mode.SYMBOLS -> symbolsLayout
            Mode.MORE_SYMBOLS -> moreSymbolsLayout
            Mode.EMOJI -> emojiLayout
        }

    private fun decoder(): Decoder = decoders.getOrPut(language) { Decoder(layouts.getOrPut(language) { Layouts.letters(language) }) }

    private fun applyLayout() {
        keyboardView?.apply {
            keyboardLayout = currentLayout()
            spaceSegments = spaceLabel()
            shiftState = shift
        }
    }

    private fun enterLabelFor(info: EditorInfo): String {
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return "⏎"
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_GO -> "Ir"
            EditorInfo.IME_ACTION_SEARCH -> "🔍"
            EditorInfo.IME_ACTION_SEND -> "➤"
            EditorInfo.IME_ACTION_NEXT -> "→"
            EditorInfo.IME_ACTION_DONE -> "✓"
            else -> "⏎"
        }
    }

    // --- Keyboard events --------------------------------------------------------------------------

    override fun onKeyTap(key: Key, x: Float, y: Float) {
        when (key.type) {
            KeyType.CHAR -> onCharacter(key.output, Tap(x, y, key.output.lowercase().firstOrNull() ?: ' '))
            KeyType.SPACE -> onSpace()
            KeyType.ENTER -> onEnter()
            KeyType.SHIFT -> onShift()
            KeyType.DELETE -> onDeleteKey()
            KeyType.SYMBOLS -> setMode(Mode.SYMBOLS)
            KeyType.MORE_SYMBOLS -> setMode(Mode.MORE_SYMBOLS)
            KeyType.EMOJI -> setMode(Mode.EMOJI)
            KeyType.LETTERS -> setMode(Mode.LETTERS)
            KeyType.VOICE -> switchToVoiceInput()
        }
    }

    override fun onAlternate(text: String, key: PlacedKey) {
        onCharacter(text, Tap(key.centerX, key.centerY, text.lowercase().first()))
    }

    override fun onSwipe(direction: KeyboardView.Swipe, onSpace: Boolean) {
        // On the space bar, left/right changes language (the ◀ ▶ arrows).
        if (onSpace && direction == KeyboardView.Swipe.RIGHT) { switchLanguage(prefs.nextLanguage(language)); return }
        if (onSpace && direction == KeyboardView.Swipe.LEFT) { switchLanguage(prefs.previousLanguage(language)); return }
        when (direction) {
            KeyboardView.Swipe.RIGHT -> onSpace()
            KeyboardView.Swipe.LEFT -> deleteWord()
            KeyboardView.Swipe.DOWN -> cycleSuggestion(+1)
            KeyboardView.Swipe.UP -> cycleSuggestion(-1)
        }
    }

    override fun onSuggestionPicked(index: Int) {
        if (typed.isNotEmpty()) {
            val (options, _) = buildOptions()
            val word = options.getOrNull(index) ?: return
            commitWord(options, index)
            commitSpaceAfterWord()
            updateAutoShift()
            refreshSuggestions()
            if (index == 0) learn(word)
        } else {
            val lc = lastCommit ?: return
            if (index !in lc.options.indices) return
            replaceLastCommit(index)
            updateAutoShift()
            refreshSuggestions()
            if (index == 0) learn(lc.verbatim)
        }
    }

    // --- Typing -----------------------------------------------------------------------------------

    private fun onCharacter(text: String, tap: Tap) {
        val isLetter = text.isNotEmpty() && text.all { it.isLetter() || it == '·' }
        if (isLetter && !symbolsMode) {
            val out = if (shift != ShiftState.OFF) text.uppercase() else text
            if (typed.isEmpty()) { lastCommit = null }
            typed.append(out)
            if (text.length == 1) taps.add(tap) else literal = true
            autoSpace = false
            currentInputConnection?.setComposingText(typed, 1)
            if (shift == ShiftState.ONCE) setShift(ShiftState.OFF)
            decode()
            refreshSuggestions()
        } else if (isLetter) {
            // Letters typed from the symbols page (e.g. accents): no correction.
            finishWord(correct = false)
            commitPlain(text)
        } else if (text.length == 1 && text[0] in SENTENCE_PUNCTUATION) {
            onPunctuation(text)
        } else {
            finishWord(correct = false)
            commitPlain(text)
        }
    }

    private fun commitPlain(text: String) {
        currentInputConnection?.commitText(text, 1)
        autoSpace = false
        lastCommit = null
        refreshSuggestions()
    }

    /** ". , ? ! : ;" go right after the word (removing our automatic space) and add a space after. */
    private fun onPunctuation(p: String) {
        val ic = currentInputConnection ?: return
        val hadWord = typed.isNotEmpty()
        finishWord(correct = correctionEnabled)
        var afterWord = hadWord
        if (autoSpace && ic.getTextBeforeCursor(1, 0)?.toString() == " ") {
            ic.deleteSurroundingText(1, 0)
            afterWord = true
        }
        val addSpace = afterWord && !symbolsMode
        ic.commitText(if (addSpace) "$p " else p, 1)
        autoSpace = addSpace
        // Swipe down/up right after a punctuation mark changes it (. → , → ? → ! …), like Fleksy.
        lastCommit = if (afterWord) punctuationChoice(p, addSpace) else null
        updateAutoShift()
        refreshSuggestions()
    }

    private fun onSpace() {
        val ic = currentInputConnection ?: return
        if (typed.isNotEmpty()) {
            finishWord(correct = correctionEnabled)
            commitSpaceAfterWord()
        } else if (autoSpace && endsWithWordAndSpace(ic.getTextBeforeCursor(2, 0))) {
            // Double space (or swipe right twice) -> ". "
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            autoSpace = true
            lastCommit = punctuationChoice(".", withSpace = true)
        } else {
            ic.commitText(" ", 1)
            autoSpace = false
            lastCommit = null
        }
        updateAutoShift()
        refreshSuggestions()
    }

    private fun commitSpaceAfterWord() {
        currentInputConnection?.commitText(" ", 1)
        lastCommit?.withSpace = true
        autoSpace = true
    }

    private fun endsWithWordAndSpace(text: CharSequence?): Boolean =
        text != null && text.length == 2 && text[1] == ' ' && text[0].isLetterOrDigit()

    private fun onEnter() {
        val ic = currentInputConnection ?: return
        finishWord(correct = correctionEnabled)
        lastCommit = null
        autoSpace = false
        val info = currentInputEditorInfo
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val multiLine = (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        val noAction = (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (multiLine || noAction || action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED) {
            sendKeyChar('\n')
        } else {
            ic.performEditorAction(action)
        }
        updateAutoShift()
        refreshSuggestions()
    }

    override fun onDeleteKey() {
        val ic = currentInputConnection ?: return
        if (typed.isNotEmpty()) {
            typed.setLength(typed.length - 1)
            while (taps.size > typed.length) taps.removeAt(taps.size - 1)
            if (typed.isEmpty()) {
                resetWord()
                ic.commitText("", 1)
            } else {
                ic.setComposingText(typed, 1)
                decode()
            }
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            lastCommit = null
            autoSpace = false
        }
        updateAutoShift()
        refreshSuggestions()
    }

    /** Swipe left: delete the word being typed, or the previous word (and the spaces after it). */
    private fun deleteWord() {
        val ic = currentInputConnection ?: return
        lastCommit = null
        autoSpace = false
        if (typed.isNotEmpty()) {
            resetWord()
            ic.commitText("", 1)
        } else if (!ic.getSelectedText(0).isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            val before = ic.getTextBeforeCursor(MAX_WORD_LOOKBACK, 0) ?: ""
            var i = before.length
            while (i > 0 && before[i - 1].isWhitespace()) i--
            if (i > 0 && isWordChar(before[i - 1])) {
                while (i > 0 && isWordChar(before[i - 1])) i--
            } else {
                while (i > 0 && !isWordChar(before[i - 1]) && !before[i - 1].isWhitespace()) i--
            }
            val count = before.length - i
            if (count > 0) ic.deleteSurroundingText(count, 0)
        }
        updateAutoShift()
        refreshSuggestions()
    }

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '·' || c == '-' || c == '’'

    private fun onShift() {
        val now = System.currentTimeMillis()
        val doubleTap = now - lastShiftTapTime < DOUBLE_TAP_MS
        lastShiftTapTime = now
        setShift(
            when {
                shift == ShiftState.LOCKED -> ShiftState.OFF
                doubleTap -> ShiftState.LOCKED
                shift == ShiftState.ONCE -> ShiftState.OFF
                else -> ShiftState.ONCE
            }
        )
    }

    private fun setShift(state: ShiftState) {
        shift = state
        keyboardView?.shiftState = state
    }

    /** Capital letter at the start of a sentence. */
    private fun updateAutoShift() {
        if (shift == ShiftState.LOCKED || typed.isNotEmpty()) return
        val ic = currentInputConnection
        val info = currentInputEditorInfo
        val caps = autoCapEnabled && !symbolsMode && ic != null && info != null && ic.getCursorCapsMode(info.inputType) != 0
        setShift(if (caps) ShiftState.ONCE else ShiftState.OFF)
    }

    private fun setMode(newMode: Mode) {
        mode = newMode
        applyLayout()
        updateAutoShift()
    }

    private fun switchLanguage(newLanguage: Language) {
        if (newLanguage == language) return
        finishWord(correct = false)
        lastCommit = null
        language = newLanguage
        prefs.language = language
        applyLayout()
        dictionaries.load(language) { refreshSuggestions() }
        suggestionBar?.showMessage(language.displayName)
    }

    /** "◀ EN · ES · CA ▶": previous, current and next language. */
    private fun spaceLabel(): List<Pair<String, Boolean>> {
        val enabled = prefs.enabledLanguages
        if (mode == Mode.EMOJI || enabled.size <= 1) return listOf(language.shortLabel to true)
        val names = if (enabled.size == 2) {
            listOf(language to true, prefs.nextLanguage(language) to false)
        } else {
            listOf(prefs.previousLanguage(language) to false, language to true, prefs.nextLanguage(language) to false)
        }
        val out = ArrayList<Pair<String, Boolean>>()
        out += "◀   " to false
        names.forEachIndexed { i, (lang, current) ->
            if (i > 0) out += " · " to false
            out += lang.shortLabel to current
        }
        out += "   ▶" to false
        return out
    }

    /** Opens the voice typing keyboard (e.g. Google voice typing), if there is one. */
    private fun switchToVoiceInput() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        for (imi in imm.enabledInputMethodList) {
            for (subtype in imm.getEnabledInputMethodSubtypeList(imi, true)) {
                if (subtype.mode == "voice") {
                    switchInputMethod(imi.id, subtype)
                    return
                }
            }
        }
        suggestionBar?.showMessage("No hay dictado por voz activado")
    }

    override fun onMenu() {
        startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun punctuationChoice(p: String, withSpace: Boolean): LastCommit {
        val options = listOf(p) + PUNCTUATION_CYCLE.filter { it != p }
        return LastCommit(options, 0, verbatim = "", withSpace = withSpace)
    }

    // --- Words and suggestions --------------------------------------------------------------------

    private fun decode() {
        val lexicon = dictionaries.get(language)
        result = if (!literal && suggestionsEnabled && lexicon != null && taps.size == typed.length) {
            decoder().decode(taps, lexicon)
        } else {
            null
        }
    }

    /**
     * Options for the word being typed: index 0 is always exactly what was typed, then the
     * dictionary words. Returns the options and the index of the one that would be committed.
     */
    private fun buildOptions(correct: Boolean = correctionEnabled): Pair<List<String>, Int> {
        val verbatim = typed.toString()
        val r = result ?: return listOf(verbatim) to 0
        val options = LinkedHashSet<String>()
        options += verbatim
        for (word in r.ordered) {
            options += if (word == r.verbatim) verbatim else TextUtil.matchCase(word, verbatim)
        }
        val list = options.toList()
        val chosen = r.autoCorrection
            ?.takeIf { correct }
            ?.let { list.indexOf(TextUtil.matchCase(it, verbatim)) }
            ?.takeIf { it >= 0 } ?: 0
        return list to chosen
    }

    /** Commits the word being typed (with correction if [correct]) and remembers it for swipe up/down. */
    private fun finishWord(correct: Boolean) {
        if (typed.isEmpty()) return
        val (options, chosen) = buildOptions(correct)
        commitWord(options, chosen)
    }

    private fun commitWord(options: List<String>, index: Int) {
        val word = options[index]
        currentInputConnection?.commitText(word, 1)
        // Only counts for words already in the dictionary; new words are added with swipe up.
        if (learningEnabled) dictionaries.recordUse(language, word)
        lastCommit = LastCommit(options, index, options[0], withSpace = false)
        resetWord()
    }

    private fun cycleSuggestion(delta: Int) {
        if (typed.isNotEmpty()) {
            // Swipe down while typing = accept like space; swipe up = keep exactly what was typed.
            finishWord(correct = delta > 0 && correctionEnabled)
            commitSpaceAfterWord()
            updateAutoShift()
            refreshSuggestions()
            return
        }
        val lc = lastCommit ?: return
        val newIndex = lc.index + delta
        when {
            newIndex < 0 -> {
                // Swipe up on the original text: add it to the dictionary.
                learn(lc.verbatim)
                return
            }
            newIndex >= lc.options.size -> return
            else -> replaceLastCommit(newIndex)
        }
        refreshSuggestions()
    }

    private fun replaceLastCommit(newIndex: Int) {
        val ic = currentInputConnection ?: return
        val lc = lastCommit ?: return
        val suffix = if (lc.withSpace) " " else ""
        val expected = lc.current + suffix
        val before = ic.getTextBeforeCursor(expected.length, 0)?.toString()
        if (before != expected) { lastCommit = null; return }
        ic.beginBatchEdit()
        ic.deleteSurroundingText(expected.length, 0)
        ic.commitText(lc.options[newIndex] + suffix, 1)
        ic.endBatchEdit()
        lc.index = newIndex
    }

    private fun learn(word: String) {
        if (!learningEnabled || word.isBlank() || word.any { !it.isLetter() && it != '·' && it != '\'' && it != '-' }) return
        if (dictionaries.learnWord(language, word)) {
            suggestionBar?.showMessage("«$word» añadida al diccionario")
        }
    }

    private fun refreshSuggestions() {
        val bar = suggestionBar ?: return
        if (!suggestionsEnabled) { bar.clear(); return }
        val lc = lastCommit
        when {
            typed.isNotEmpty() -> {
                val (options, chosen) = buildOptions()
                bar.show(labelsFor(options), chosen)
            }
            lc != null -> bar.show(labelsFor(lc.options), lc.index)
            else -> bar.clear()
        }
    }

    /** Shows what was typed in «quotes» when it is not a dictionary word. */
    private fun labelsFor(options: List<String>): List<String> {
        val lexicon = dictionaries.get(language)
        return options.mapIndexed { i, w -> if (i == 0 && lexicon != null && w.any { it.isLetter() } && !lexicon.contains(w.lowercase())) "«$w»" else w }
    }

    private fun resetWord() {
        typed.setLength(0)
        taps.clear()
        literal = false
        result = null
    }

    companion object {
        private const val DOUBLE_TAP_MS = 350L
        private const val MAX_WORD_LOOKBACK = 64
        private const val SENTENCE_PUNCTUATION = ".,?!:;"
        private val PUNCTUATION_CYCLE = listOf(".", ",", "?", "!", ":", ";")

        private val PASSWORD_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )
        private val NO_CORRECTION_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_FILTER,
        )
    }
}
