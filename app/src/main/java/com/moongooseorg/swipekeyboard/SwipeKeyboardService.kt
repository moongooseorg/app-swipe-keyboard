package com.moongooseorg.swipekeyboard

import android.graphics.PointF
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import java.util.ArrayDeque

class SwipeKeyboardService : InputMethodService(), KeyboardView.Listener {

    private lateinit var preferences: Preferences
    private lateinit var dictionary: Dictionary
    private lateinit var decoder: GestureDecoder
    private var view: KeyboardView? = null

    private val composing = StringBuilder()
    private var composingFromGesture = false
    private var composeStart = 0
    private var pendingSpace = false
    private var shift = ShiftState.OFF
    private var autoShifted = false
    private var lastShiftTap = 0L
    private var lastSpaceTap = 0L

    private var cursor = 0
    private var hasSelection = false
    private val expectedCursors = ArrayDeque<Int>()

    private var suggestionsEnabled = true
    private var learningEnabled = true
    private var slots: Array<String?> = arrayOfNulls(3)

    /** An already written word that the suggestions would replace, and how much of it lies either side of the cursor. */
    private class Revision(val word: String, val before: Int, val after: Int)

    private var revision: Revision? = null
    private var offeringDeletedSwipe = false
    private var guesses: List<String> = emptyList()
    private val rejected = HashSet<String>()
    private val recentGuesses = LinkedHashMap<String, List<String>>()

    override fun onCreate() {
        super.onCreate()
        preferences = Preferences(this)
        dictionary = Dictionary(this)
        decoder = GestureDecoder(dictionary)
        dictionary.load()
    }

    override fun onDestroy() {
        dictionary.flush()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val kv = KeyboardView(this)
        kv.listener = this
        kv.setOnApplyWindowInsetsListener { v, insets ->
            val bottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            if (v.paddingBottom != bottom) {
                v.setPadding(0, 0, 0, bottom)
                v.requestLayout()
            }
            insets
        }
        view = kv
        return kv
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        dictionary.allowOffensive = preferences.allowOffensiveWords
        composing.clear()
        composingFromGesture = false
        pendingSpace = false
        expectedCursors.clear()
        cursor = info.initialSelStart.coerceAtLeast(0)
        hasSelection = info.initialSelStart != info.initialSelEnd

        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val isPassword = cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) || cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val noSuggestions = info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        val textClass = cls == InputType.TYPE_CLASS_TEXT
        val urlOrEmail = textClass && (
            variation == InputType.TYPE_TEXT_VARIATION_URI ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )
        suggestionsEnabled = textClass && !isPassword && !noSuggestions && !urlOrEmail
        learningEnabled = suggestionsEnabled && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0

        val kv = view ?: return
        kv.mode = when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME -> Mode.NUMBERS
            else -> Mode.LETTERS
        }
        kv.swipeEnabled = textClass && !isPassword
        kv.enterAction = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) {
            EditorInfo.IME_ACTION_UNSPECIFIED
        } else {
            info.imeOptions and EditorInfo.IME_MASK_ACTION
        }
        shift = ShiftState.OFF
        autoShifted = false
        clearSuggestions()
        updateAutoShift()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        finishWord()
        pendingSpace = false
        clearSuggestions()
        dictionary.flush()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        hasSelection = newSelStart != newSelEnd
        if (!hasSelection && expectedCursors.contains(newSelEnd)) {
            while (expectedCursors.isNotEmpty()) {
                if (expectedCursors.pollFirst() == newSelEnd) break
            }
            return
        }
        expectedCursors.clear()
        cursor = newSelStart
        val moved = oldSelStart != newSelStart || oldSelEnd != newSelEnd
        if (!moved && composing.isEmpty()) return
        if (composing.isNotEmpty()) {
            rememberGuesses()
            composing.clear()
            composingFromGesture = false
            finishComposing()
        }
        pendingSpace = false
        clearSuggestions()
        updateAutoShift()
        if (!hasSelection) offerRevision()
    }

    private fun expect() {
        expectedCursors.addLast(cursor)
        while (expectedCursors.size > 32) expectedCursors.pollFirst()
    }

    private fun setComposing(text: String) {
        val ic = currentInputConnection ?: return
        if (composing.isEmpty() && !composingFromGesture) composeStart = cursor
        ic.setComposingText(text, 1)
        cursor = composeStart + text.length
        composing.setLength(0)
        composing.append(text)
        expect()
    }

    private fun commit(text: String) {
        val ic = currentInputConnection ?: return
        if (composing.isNotEmpty()) {
            cursor = composeStart + text.length
            composing.clear()
            composingFromGesture = false
        } else {
            cursor += text.length
        }
        ic.commitText(text, 1)
        expect()
    }

    private fun finishWord() {
        if (composing.isEmpty()) return
        val word = composing.toString()
        if (learningEnabled) dictionary.learn(word, false)
        rememberGuesses()
        composing.clear()
        composingFromGesture = false
        finishComposing()
    }

    private fun finishComposing() {
        val ic = currentInputConnection ?: return
        ic.finishComposingText()
        expect()
    }

    private fun setSuggestions(values: Array<String?>) {
        slots = values
        view?.suggestions = values
        revision = null
        offeringDeletedSwipe = false
    }

    private fun clearSuggestions() {
        setSuggestions(arrayOfNulls(3))
        rejected.clear()
    }

    private fun rememberGuesses() {
        if (composingFromGesture) rememberGuesses(composing.toString(), guesses)
    }

    private fun rememberGuesses(word: String, guesses: List<String>) {
        val key = word.lowercase()
        recentGuesses.remove(key)
        recentGuesses[key] = guesses
        if (recentGuesses.size > MAX_RECENT_GUESSES) recentGuesses.remove(recentGuesses.keys.first())
    }

    private fun wordAtCursor(): Revision? {
        val ic = currentInputConnection ?: return null
        fun isWordChar(c: Char) = c.isLetter() || c == '\'' || c == '’'
        val before = (ic.getTextBeforeCursor(CONTEXT_CHARS, 0) ?: "").takeLastWhile(::isWordChar)
        val after = (ic.getTextAfterCursor(CONTEXT_CHARS, 0) ?: "").takeWhile(::isWordChar)
        if (before.length == CONTEXT_CHARS || after.length == CONTEXT_CHARS) return null
        val start = before.dropWhile { !it.isLetter() }
        val end = after.dropLastWhile { !it.isLetter() }
        val word = "$start$end"
        if (word.isEmpty() || !word.first().isLetter() || !word.last().isLetter()) return null
        return Revision(word, start.length, end.length)
    }

    private fun offerRevision() {
        if (!suggestionsEnabled) return
        val target = wordAtCursor() ?: return
        val plain = target.word.replace('’', '\'')
        val options = (recentGuesses[plain.lowercase()].orEmpty() + dictionary.similar(plain, 3))
            .map { matchCase(it, plain) }
            .filter { !it.equals(plain, ignoreCase = true) }
            .distinct()
        if (options.isEmpty()) return
        setSuggestions(arrayOf(options[0], target.word, options.getOrNull(1)))
        revision = target
    }

    private fun revise(target: Revision, word: String) {
        if (word == target.word) return
        val current = wordAtCursor()
        if (current == null || current.word != target.word || current.before != target.before) {
            clearSuggestions()
            return
        }
        val ic = currentInputConnection ?: return
        val others = slots.filterNotNull().filter { it != word }
        ic.beginBatchEdit()
        ic.deleteSurroundingText(target.before, target.after)
        cursor = (cursor - target.before).coerceAtLeast(0)
        expect()
        commit(word)
        ic.endBatchEdit()
        if (learningEnabled) dictionary.learn(word, false)
        rememberGuesses(word, others)
        setSuggestions(arrayOf(others.getOrNull(0), word, others.getOrNull(1)))
        revision = Revision(word, word.length, 0)
    }

    private fun composeSwipe(word: String) {
        composingFromGesture = false
        setComposing(word)
        composingFromGesture = true
        pendingSpace = true
        consumeShift()
    }

    private fun setShift(state: ShiftState, auto: Boolean = false) {
        shift = state
        autoShifted = auto && state == ShiftState.ON
        view?.shiftState = state
    }

    private fun updateAutoShift() {
        if (shift == ShiftState.LOCKED) return
        val info = currentInputEditorInfo
        val ic = currentInputConnection
        val caps = info != null && ic != null && composing.isEmpty() &&
            info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            ic.getCursorCapsMode(info.inputType) != 0
        if (caps) setShift(ShiftState.ON, auto = true)
        else if (autoShifted) setShift(ShiftState.OFF)
    }

    private fun consumeShift() {
        if (shift == ShiftState.ON) setShift(ShiftState.OFF)
    }

    private fun applyCase(word: String): String = when (shift) {
        ShiftState.LOCKED -> word.uppercase()
        ShiftState.ON -> word.replaceFirstChar { it.titlecase() }
        ShiftState.OFF -> word
    }

    private fun matchCase(word: String, typed: String): String = when {
        typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase()
        typed.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.titlecase() }
        else -> word
    }

    override fun onKey(key: Key) {
        when (key.type) {
            KeyType.CHAR -> handleText(key.output)
            KeyType.SHIFT -> handleShift()
            KeyType.SPACE -> handleSpace()
            KeyType.ENTER -> handleEnter()
            KeyType.NUMBERS -> view?.mode = Mode.NUMBERS
            KeyType.LETTERS -> {
                view?.mode = Mode.LETTERS
                updateAutoShift()
            }
            KeyType.BACKSPACE -> Unit
        }
    }

    override fun onLongPressText(text: String) = handleText(text)

    private fun handleShift() {
        val now = SystemClock.uptimeMillis()
        val next = when {
            shift == ShiftState.LOCKED -> ShiftState.OFF
            shift == ShiftState.ON && now - lastShiftTap < 350 -> ShiftState.LOCKED
            shift == ShiftState.ON -> ShiftState.OFF
            else -> ShiftState.ON
        }
        lastShiftTap = now
        setShift(next)
    }

    private fun handleText(text: String) {
        val c = text[0]
        rejected.clear()
        val isWordChar = c.isLetter() || (c == '\'' && composing.isNotEmpty() && !composingFromGesture)
        if (isWordChar && text.length == 1) {
            if (composingFromGesture || pendingSpace) {
                finishWord()
                if (pendingSpace) commit(" ")
                pendingSpace = false
                updateAutoShift()
            }
            val out = applyCase(text)
            consumeShift()
            if (suggestionsEnabled) {
                setComposing(composing.toString() + out)
                updateTypingSuggestions()
            } else {
                commit(out)
                clearSuggestions()
            }
            return
        }
        finishWord()
        pendingSpace = false
        commit(text)
        clearSuggestions()
        if (shift == ShiftState.ON && !autoShifted) consumeShift()
        updateAutoShift()
    }

    private fun handleSpace() {
        val now = SystemClock.uptimeMillis()
        if (composing.isNotEmpty() || pendingSpace) {
            finishWord()
            pendingSpace = false
            commit(" ")
        } else {
            val before = currentInputConnection?.getTextBeforeCursor(2, 0)
            if (now - lastSpaceTap < 600 && before != null && before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
                deleteBefore(1)
                commit(". ")
            } else {
                commit(" ")
            }
        }
        lastSpaceTap = now
        clearSuggestions()
        updateAutoShift()
    }

    private fun handleEnter() {
        finishWord()
        pendingSpace = false
        clearSuggestions()
        val info = currentInputEditorInfo
        val action = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val noEnterAction = info != null && info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            currentInputConnection?.performEditorAction(action)
        } else {
            sendKeyChar('\n')
            cursor += 1
            expect()
        }
        updateAutoShift()
    }

    private fun deleteBefore(n: Int) {
        val ic = currentInputConnection ?: return
        ic.deleteSurroundingText(n, 0)
        cursor = (cursor - n).coerceAtLeast(0)
        expect()
    }

    override fun onBackspace() {
        val ic = currentInputConnection ?: return
        if (hasSelection) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return
        }
        if (composing.isNotEmpty()) {
            if (composingFromGesture) {
                rejected += composing.toString().lowercase()
                setComposing("")
                finishComposing()
                composing.clear()
                composingFromGesture = false
                pendingSpace = false
                val rest = guesses.filter { it.lowercase() !in rejected }
                setSuggestions(arrayOf(rest.getOrNull(1), rest.getOrNull(0), rest.getOrNull(2)))
                offeringDeletedSwipe = rest.isNotEmpty()
                updateAutoShift()
            } else {
                val next = composing.substring(0, composing.length - 1)
                if (next.isEmpty()) {
                    setComposing("")
                    finishComposing()
                    composing.clear()
                    clearSuggestions()
                    updateAutoShift()
                } else {
                    setComposing(next)
                    updateTypingSuggestions()
                }
            }
            return
        }
        pendingSpace = false
        val before: CharSequence = ic.getTextBeforeCursor(2, 0) ?: ""
        when {
            before.isEmpty() -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            before.length == 2 && Character.isSurrogatePair(before[0], before[1]) -> deleteBefore(2)
            else -> deleteBefore(1)
        }
        clearSuggestions()
        updateAutoShift()
    }

    override fun onGesture(points: List<PointF>, times: LongArray) {
        val kv = view ?: return
        if (composing.isNotEmpty()) rejected.clear()
        val before: CharSequence = currentInputConnection?.getTextBeforeCursor(CONTEXT_CHARS, 0) ?: ""
        val previous = WordPairs.lastWordOf(before, CONTEXT_CHARS)
        val results = decoder.decode(points, times, kv.letterGeometry(), 4, previous, rejected)
        if (results.isEmpty()) return

        val needsSpace = when {
            composing.isNotEmpty() || pendingSpace -> true
            else -> {
                val last = before.lastOrNull()
                last != null && !last.isWhitespace() && last !in "([{\"'“‘/@#\n"
            }
        }
        finishWord()
        pendingSpace = false
        if (needsSpace) commit(" ")
        updateAutoShift()

        val cased = results.map { applyCase(it) }
        guesses = cased
        composeSwipe(cased[0])
        setSuggestions(arrayOf(cased.getOrNull(1), cased[0], cased.getOrNull(2)))
    }

    private fun updateTypingSuggestions() {
        if (!suggestionsEnabled || composing.isEmpty()) {
            clearSuggestions()
            return
        }
        val typed = composing.toString()
        val found = dictionary.suggest(typed, 3).map { matchCase(it, typed) }
        val best = found.firstOrNull()
        if (best == null || best == typed) {
            setSuggestions(arrayOf(found.getOrNull(1), typed, found.getOrNull(2)))
        } else {
            val others = found.drop(1).filter { it != typed }
            setSuggestions(arrayOf(typed, best, others.firstOrNull()))
        }
    }

    override fun onSuggestion(index: Int) {
        val word = slots.getOrNull(index) ?: return
        if (composingFromGesture) {
            setComposing(word)
            val others = slots.filterNotNull().filter { it != word }
            setSuggestions(arrayOf(others.getOrNull(0), word, others.getOrNull(1)))
            return
        }
        if (composing.isNotEmpty()) {
            if (learningEnabled) dictionary.learn(word, explicit = true)
            commit(word)
            pendingSpace = true
            clearSuggestions()
            return
        }
        if (offeringDeletedSwipe) {
            val others = slots.filterNotNull().filter { it != word }
            composeSwipe(word)
            setSuggestions(arrayOf(others.getOrNull(0), word, others.getOrNull(1)))
            return
        }
        revision?.let { revise(it, word) }
    }

    override fun onSuggestionLongPress(index: Int) {
        val word = slots.getOrNull(index) ?: return
        if (dictionary.forget(word)) {
            Toast.makeText(this, "Removed \"$word\" from learned words", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCursorMove(steps: Int) {
        if (composing.isNotEmpty()) finishWord()
        pendingSpace = false
        val ic = currentInputConnection ?: return
        val wanted = kotlin.math.abs(steps)
        // An arrow key pressed at either end of the text would move the focus to another control.
        val room = if (hasSelection) null else if (steps > 0) ic.getTextAfterCursor(wanted, 0) else ic.getTextBeforeCursor(wanted, 0)
        val code = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(room?.length ?: wanted) { sendDownUpKeyEvents(code) }
    }

    override fun onSpaceLongPress() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    private companion object {
        const val CONTEXT_CHARS = 48
        const val MAX_RECENT_GUESSES = 50
    }
}
