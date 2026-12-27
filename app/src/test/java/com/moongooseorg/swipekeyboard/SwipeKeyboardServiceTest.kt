package com.moongooseorg.swipekeyboard

import android.graphics.Insets
import android.inputmethodservice.InputMethodService
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowService
import org.robolectric.shadows.ShadowToast

@Implements(InputMethodService::class)
class ShadowEditorService : ShadowService() {
    var connection: InputConnection? = null
    var editorInfo: EditorInfo? = null

    @Implementation
    fun getCurrentInputConnection(): InputConnection? = connection

    @Implementation
    fun getCurrentInputEditorInfo(): EditorInfo? = editorInfo
}

class FakeEditor(view: View) : BaseInputConnection(view, true) {
    private val buffer = SpannableStringBuilder().also { Selection.setSelection(it, 0) }
    val keys = ArrayList<Int>()
    val actions = ArrayList<Int>()

    override fun getEditable(): Editable = buffer

    override fun performEditorAction(actionCode: Int): Boolean =
        if (actionCode == EditorInfo.IME_ACTION_UNSPECIFIED) {
            sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        } else {
            actions.add(actionCode)
        }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        keys += event.keyCode
        val start = Selection.getSelectionStart(buffer)
        val end = Selection.getSelectionEnd(buffer)
        when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER -> buffer.replace(start, end, "\n")
            KeyEvent.KEYCODE_DEL -> if (start != end) buffer.delete(start, end) else if (start > 0) buffer.delete(start - 1, start)
            KeyEvent.KEYCODE_DPAD_LEFT -> Selection.setSelection(buffer, (start - 1).coerceAtLeast(0))
            KeyEvent.KEYCODE_DPAD_RIGHT -> Selection.setSelection(buffer, (end + 1).coerceAtMost(buffer.length))
        }
        return true
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowEditorService::class])
class SwipeKeyboardServiceTest {

    private lateinit var controller: ServiceController<SwipeKeyboardService>
    private lateinit var service: SwipeKeyboardService
    private lateinit var view: KeyboardView
    private lateinit var editor: FakeEditor

    private val text get() = editor.editable.toString()
    private val suggestions get() = view.suggestions.toList()

    @Before
    fun setUp() {
        advanceTime(5000)
        controller = Robolectric.buildService(SwipeKeyboardService::class.java).create()
        service = controller.get()
        val field = SwipeKeyboardService::class.java.getDeclaredField("dictionary").apply { isAccessible = true }
        waitUntil("service dictionary") { (field.get(service) as Dictionary).ready }
        view = service.onCreateInputView() as KeyboardView
        view.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), 0)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        open()
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    private fun open(
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        imeOptions: Int = EditorInfo.IME_ACTION_UNSPECIFIED,
        initial: String = ""
    ) {
        editor = FakeEditor(view)
        editor.editable.append(initial)
        Selection.setSelection(editor.editable, initial.length)
        val info = EditorInfo().apply {
            this.inputType = inputType
            this.imeOptions = imeOptions
            initialSelStart = initial.length
            initialSelEnd = initial.length
        }
        val shadow = Shadow.extract<ShadowEditorService>(service)
        shadow.connection = editor
        shadow.editorInfo = info
        service.onStartInputView(info, false)
    }

    private fun act(block: () -> Unit) {
        val before = selection()
        block()
        val after = selection()
        if (before != after) notifySelection(before, after)
    }

    private fun selection() =
        Selection.getSelectionStart(editor.editable) to Selection.getSelectionEnd(editor.editable)

    private fun notifySelection(before: Pair<Int, Int>, after: Pair<Int, Int>) = service.onUpdateSelection(
        before.first, before.second, after.first, after.second,
        BaseInputConnection.getComposingSpanStart(editor.editable), BaseInputConnection.getComposingSpanEnd(editor.editable)
    )

    private fun select(start: Int, end: Int = start) = act { Selection.setSelection(editor.editable, start, end) }

    private fun press(type: KeyType) = act { service.onKey(Key(type, "")) }

    private fun type(input: String) = input.forEach { c ->
        if (c == ' ') press(KeyType.SPACE) else act { service.onKey(Key(KeyType.CHAR, c.toString())) }
    }

    private fun backspace() = act { service.onBackspace() }

    private fun swipe(word: String) {
        val g = gestureFor(word, view.letterGeometry())
        act { service.onGesture(g.points, g.times) }
    }

    private fun choose(word: String) {
        val index = suggestions.indexOf(word)
        assertTrue("$word not in $suggestions", index >= 0)
        act { service.onSuggestion(index) }
    }

    @Test
    fun typingWritesTextAndSuggests() {
        type("hel")
        assertEquals("hel", text)
        assertTrue("hel" in suggestions)
        assertEquals(3, suggestions.filterNotNull().size)
        type("lo world")
        assertEquals("hello world", text)
    }

    @Test
    fun spaceAndPunctuationClearSuggestions() {
        type("hello ")
        assertTrue(suggestions.all { it == null })
        type("hello,")
        assertTrue(suggestions.all { it == null })
        assertEquals("hello hello,", text)
    }

    @Test
    fun apostropheContinuesAWord() {
        type("don't")
        assertEquals("don't", text)
        assertTrue("don't" in suggestions)
    }

    @Test
    fun choosingASuggestionReplacesTheWordAndSpacesTheNext() {
        type("keyboar")
        choose("keyboard")
        assertEquals("keyboard", text)
        type("a")
        assertEquals("keyboard a", text)
    }

    @Test
    fun punctuationAndSpaceAfterASuggestionAddNoExtraSpace() {
        type("keyboar")
        choose("keyboard")
        type(", keyboar")
        choose("keyboard")
        type(" a")
        assertEquals("keyboard, keyboard a", text)
    }

    @Test
    fun suggestionsFollowTheTypedCase() {
        type("Keyboar")
        assertTrue("Keyboard" in suggestions)
        type(" KEYBOAR")
        assertTrue("KEYBOARD" in suggestions)
    }

    @Test
    fun doubleSpaceInsertsAFullStop() {
        type("hello  ")
        assertEquals("hello. ", text)
    }

    @Test
    fun slowOrRepeatedSpacesStaySpaces() {
        type("hello ")
        advanceTime(700)
        type(" ")
        assertEquals("hello  ", text)
        open()
        type("!  ")
        assertEquals("!  ", text)
    }

    @Test
    fun shiftAppliesToOneLetter() {
        press(KeyType.SHIFT)
        assertEquals(ShiftState.ON, view.shiftState)
        type("ab")
        assertEquals("Ab", text)
        assertEquals(ShiftState.OFF, view.shiftState)
    }

    @Test
    fun doubleShiftLocksCapitals() {
        press(KeyType.SHIFT)
        press(KeyType.SHIFT)
        assertEquals(ShiftState.LOCKED, view.shiftState)
        type("ab")
        press(KeyType.SHIFT)
        type("c")
        assertEquals("ABc", text)
    }

    @Test
    fun slowSecondShiftTurnsItOff() {
        press(KeyType.SHIFT)
        advanceTime(500)
        press(KeyType.SHIFT)
        assertEquals(ShiftState.OFF, view.shiftState)
    }

    @Test
    fun sentencesAreCapitalisedWhenRequested() {
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        assertEquals(ShiftState.ON, view.shiftState)
        type("hi. yes")
        assertEquals("Hi. Yes", text)
    }

    @Test
    fun sentencesAreNotCapitalisedOtherwise() {
        assertEquals(ShiftState.OFF, view.shiftState)
        type("hi. yes")
        assertEquals("hi. yes", text)
    }

    @Test
    fun backspaceEditsTheCurrentWord() {
        type("hel")
        backspace()
        assertEquals("he", text)
        assertTrue("he" in suggestions)
        backspace()
        backspace()
        assertEquals("", text)
        assertTrue(suggestions.all { it == null })
    }

    @Test
    fun backspaceRemovesCommittedCharactersAndWholeEmoji() {
        open(initial = "ab\uD83D\uDE00")
        backspace()
        assertEquals("ab", text)
        backspace()
        assertEquals("a", text)
    }

    @Test
    fun backspaceDeletesTheSelection() {
        open(initial = "hello world")
        select(0, 6)
        backspace()
        assertEquals("world", text)
        assertEquals(listOf(KeyEvent.KEYCODE_DEL), editor.keys)
    }

    @Test
    fun backspaceInAnEmptyFieldIsForwarded() {
        backspace()
        assertEquals(listOf(KeyEvent.KEYCODE_DEL), editor.keys)
    }

    @Test
    fun enterPerformsTheEditorAction() {
        open(imeOptions = EditorInfo.IME_ACTION_SEARCH)
        assertEquals(EditorInfo.IME_ACTION_SEARCH, view.enterAction)
        type("hi")
        press(KeyType.ENTER)
        assertEquals(listOf(EditorInfo.IME_ACTION_SEARCH), editor.actions)
        assertEquals("hi", text)
    }

    @Test
    fun enterInsertsANewlineWithoutAnAction() {
        for (options in listOf(
            EditorInfo.IME_ACTION_UNSPECIFIED, EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        )) {
            open(imeOptions = options)
            type("hi")
            press(KeyType.ENTER)
            assertEquals("hi\n", text)
            assertTrue(editor.actions.isEmpty())
        }
    }

    @Test
    fun modeKeysSwitchLayouts() {
        press(KeyType.NUMBERS)
        assertEquals(Mode.NUMBERS, view.mode)
        type("12345 67890")
        assertEquals(Mode.NUMBERS, view.mode)
        assertEquals("12345 67890", text)
        press(KeyType.LETTERS)
        assertEquals(Mode.LETTERS, view.mode)
    }

    @Test
    fun longPressTextIsInserted() {
        type("hi")
        act { service.onLongPressText("%") }
        assertEquals("hi%", text)
    }

    @Test
    fun swipesInsertSpacedWords() {
        swipe("hello")
        assertEquals("hello", text)
        assertEquals("hello", suggestions[1])
        swipe("world")
        assertEquals("hello world", text)
        type("a")
        assertEquals("hello world a", text)
    }

    @Test
    fun swipeSpacingDependsOnThePrecedingCharacter() {
        open(initial = "a")
        swipe("hello")
        assertEquals("a hello", text)
        open(initial = "(")
        swipe("hello")
        assertEquals("(hello", text)
    }

    @Test
    fun swipesConsiderThePrecedingWord() {
        val pairs = (SwipeKeyboardService::class.java.getDeclaredField("dictionary").apply { isAccessible = true }
            .get(service) as Dictionary)
        waitUntil("word pairs") { pairs.pairs != null }
        open(initial = "for")
        swipe("our")
        assertEquals("for our", text)
        open(initial = "one")
        swipe("our")
        assertEquals("one or", text)
    }

    @Test
    fun swipesFollowShift() {
        press(KeyType.SHIFT)
        swipe("hello")
        assertEquals("Hello", text)
        press(KeyType.SHIFT)
        press(KeyType.SHIFT)
        swipe("world")
        assertEquals("Hello WORLD", text)
    }

    @Test
    fun swipeAlternativesReplaceTheWord() {
        swipe("hello")
        val alternative = suggestions[0]!!
        choose(alternative)
        assertEquals(alternative, text)
        assertEquals(alternative, suggestions[1])
        assertTrue("hello" in suggestions)
    }

    @Test
    fun backspaceRemovesAWholeSwipedWord() {
        swipe("hello")
        swipe("world")
        backspace()
        assertEquals("hello ", text)
        assertFalse("world" in suggestions)
        backspace()
        assertEquals("hello", text)
        assertTrue(suggestions.all { it == null })
    }

    @Test
    fun aDeletedSwipeOffersItsAlternatives() {
        swipe("hello")
        swipe("world")
        val alternative = suggestions[0]!!
        backspace()
        choose(alternative)
        assertEquals("hello $alternative", text)
        swipe("hello")
        assertEquals("hello $alternative hello", text)
    }

    @Test
    fun typingAfterADeletedSwipeWithdrawsItsAlternatives() {
        open(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        swipe("hello")
        backspace()
        type("a")
        assertTrue(suggestions.all { it == null })
        act { service.onSuggestion(1) }
        assertEquals("a", text)
    }

    @Test
    fun swipingAgainAvoidsTheDeletedWordUntilAnotherIsKept() {
        swipe("to")
        assertEquals("to", text)
        backspace()
        swipe("to")
        assertEquals("too", text)
        swipe("to")
        assertEquals("too to", text)
    }

    @Test
    fun tappingAnEarlierSwipeOffersItsGuesses() {
        swipe("hello")
        val alternative = suggestions[0]!!
        swipe("world")
        select(2)
        assertEquals("hello", suggestions[1])
        choose(alternative)
        assertEquals("$alternative world", text)
        choose("hello")
        assertEquals("hello world", text)
    }

    @Test
    fun tappingTheSwipeInProgressOffersItsGuesses() {
        swipe("hello")
        val alternative = suggestions[0]!!
        select(3)
        choose(alternative)
        assertEquals(alternative, text)
    }

    @Test
    fun tappingAnOlderWordOffersSimilarOnes() {
        open(initial = "Thw, end")
        select(1)
        assertEquals("Thw", suggestions[1])
        choose("The")
        assertEquals("The, end", text)
        assertEquals(3 to 3, selection())
        type("m")
        assertEquals("Them, end", text)
    }

    @Test
    fun revisionsAreOfferedOnlyForAWordUnderTheCursor() {
        open(initial = "hello  42 world")
        select(6)
        assertTrue(suggestions.all { it == null })
        select(8)
        assertTrue(suggestions.all { it == null })
        select(0, 5)
        assertTrue(suggestions.all { it == null })
        open(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, initial = "hello world")
        select(2)
        assertTrue(suggestions.all { it == null })
    }

    @Test
    fun unrecognisedSwipesChangeNothing() {
        val g = gestureFor("hello", view.letterGeometry())
        act { service.onGesture(g.points.take(1), longArrayOf(0)) }
        assertEquals("", text)
    }

    @Test
    fun passwordFieldsDisableAssistance() {
        for (variation in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )) {
            open(InputType.TYPE_CLASS_TEXT or variation)
            assertFalse(view.swipeEnabled)
            type("zqxv zqxv ")
            assertEquals("zqxv zqxv ", text)
        }
        open()
        type("zqx")
        assertFalse("zqxv" in suggestions)
    }

    @Test
    fun addressAndNoSuggestionFieldsShowNoSuggestions() {
        for (flags in listOf(
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        )) {
            open(InputType.TYPE_CLASS_TEXT or flags)
            type("hel")
            assertTrue(suggestions.all { it == null })
            assertEquals("hel", text)
            assertTrue(view.swipeEnabled)
        }
    }

    @Test
    fun numericFieldsOpenTheKeypad() {
        for (cls in listOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME)) {
            open()
            assertEquals(Mode.LETTERS, view.mode)
            open(cls)
            assertEquals(Mode.NUMBERS, view.mode)
            assertFalse(view.swipeEnabled)
        }
    }

    @Test
    fun repeatedWordsAreLearned() {
        type("zqxv ")
        type("zqx")
        assertFalse("zqxv" in suggestions)
        type("v ")
        type("zqx")
        assertTrue("zqxv" in suggestions)
    }

    @Test
    fun choosingTheTypedWordLearnsItImmediately() {
        type("zqxv")
        choose("zqxv")
        type(" zqx")
        assertTrue("zqxv" in suggestions)
    }

    @Test
    fun privateFieldsDoNotLearn() {
        open(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        type("zqxv zqxv zqx")
        assertFalse("zqxv" in suggestions)
    }

    @Test
    fun closingTheKeyboardSavesLearnedWords() {
        type("zqxv")
        service.onFinishInputView(true)
        waitUntil("learned words file") { userWordsFile.exists() && "zqxv\t1" in userWordsFile.readLines() }
    }

    @Test
    fun holdingASuggestionForgetsALearnedWord() {
        type("zqxv zqxv zqx")
        service.onSuggestionLongPress(suggestions.indexOf("zqxv"))
        assertEquals("Removed \"zqxv\" from learned words", ShadowToast.getTextOfLatestToast())
        type("v")
        backspace()
        assertFalse("zqxv" in suggestions)
    }

    @Test
    fun holdingAnUnlearnedSuggestionDoesNothing() {
        type("keyboar")
        service.onSuggestionLongPress(suggestions.indexOf("keyboard"))
        assertNull(ShadowToast.getLatestToast())
    }

    @Test
    fun cursorMovesSendArrowKeys() {
        type("hello")
        act { service.onCursorMove(-2) }
        act { service.onCursorMove(1) }
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT), editor.keys)
        type("x")
        assertEquals("hellxo", text)
    }

    @Test
    fun cursorMovesStopAtTheEndsOfTheText() {
        open(initial = "abc")
        act { service.onCursorMove(2) }
        assertTrue(editor.keys.isEmpty())
        act { service.onCursorMove(-5) }
        assertEquals(3, editor.keys.size)
        act { service.onCursorMove(-1) }
        assertEquals(3, editor.keys.size)
        assertEquals(0 to 0, selection())
    }

    @Test
    fun movingTheCursorEndsTheWord() {
        type("hello")
        select(0)
        assertEquals("hello", suggestions[1])
        type("a")
        assertEquals("ahello", text)
    }

    @Test
    fun offensiveWordsFollowTheSetting() {
        type("shi")
        assertFalse("shit" in suggestions)
        swipe("fuck")
        assertFalse(suggestions.any { it == "fuck" })
        Preferences(appContext).allowOffensiveWords = true
        open()
        swipe("fuck")
        assertTrue("fuck" in suggestions)
    }

    @Test
    fun offensiveWordsCanStillBeTyped() {
        type("shit happens")
        assertEquals("shit happens", text)
    }

    @Test
    fun navigationBarInsetPadsTheKeyboard() {
        val insets = WindowInsets.Builder().setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 48)).build()
        view.dispatchApplyWindowInsets(insets)
        assertEquals(48, view.paddingBottom)
    }

    @Test
    fun fullscreenModeIsNeverUsed() {
        assertFalse(service.onEvaluateFullscreenMode())
    }
}
