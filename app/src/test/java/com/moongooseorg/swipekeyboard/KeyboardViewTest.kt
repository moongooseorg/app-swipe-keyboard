package com.moongooseorg.swipekeyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PointF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class KeyboardViewTest {

    private class Recorder : KeyboardView.Listener {
        val events = ArrayList<String>()
        var points: List<PointF> = emptyList()
        var times = LongArray(0)
        override fun onKey(key: Key) { events += if (key.type == KeyType.CHAR) "key:${key.output}" else "key:${key.type}" }
        override fun onLongPressText(text: String) { events += "long:$text" }
        override fun onBackspace() { events += "backspace" }
        override fun onGesture(points: List<PointF>, times: LongArray) {
            events += "gesture"
            this.points = points
            this.times = times
        }
        override fun onSuggestion(index: Int) { events += "suggestion:$index" }
        override fun onSuggestionLongPress(index: Int) { events += "suggestionLong:$index" }
        override fun onCursorMove(steps: Int) { events += "cursor:$steps" }
        override fun onSpaceLongPress() { events += "spaceLong" }
    }

    private val recorder = Recorder()
    private val events get() = recorder.events
    private lateinit var view: KeyboardView

    @Before
    fun setUp() {
        view = KeyboardView(appContext)
        view.listener = recorder
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun send(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        view.onTouchEvent(event)
        event.recycle()
    }

    private fun down(x: Float, y: Float) = send(MotionEvent.ACTION_DOWN, x, y)
    private fun move(x: Float, y: Float) = send(MotionEvent.ACTION_MOVE, x, y)
    private fun up(x: Float = 0f, y: Float = 0f) = send(MotionEvent.ACTION_UP, x, y)

    private fun tap(x: Float, y: Float) {
        down(x, y)
        up(x, y)
    }

    private fun sendTwo(action: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
        val now = SystemClock.uptimeMillis()
        val properties = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i } }
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply { x = x0; y = y0 },
            MotionEvent.PointerCoords().apply { x = x1; y = y1 }
        )
        view.onTouchEvent(MotionEvent.obtain(now, now, action, 2, properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0))
    }

    private fun drawnText(): List<String> {
        val canvas = Canvas(Bitmap.createBitmap(1000, view.measuredHeight, Bitmap.Config.ARGB_8888))
        view.draw(canvas)
        val shadow = shadowOf(canvas)
        return (0 until shadow.textHistoryCount).map { shadow.getDrawnTextEvent(it).text }
    }

    @Test
    fun heightCoversSuggestionsRowsAndPadding() {
        assertEquals(304, view.measuredHeight)
        view.setPadding(0, 0, 0, 48)
        view.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), 0)
        assertEquals(352, view.measuredHeight)
    }

    @Test
    fun letterGeometryReportsKeyCentres() {
        val g = view.letterGeometry()
        assertEquals(26, g.centers.size)
        assertEquals(PointF(50f, 115f), g.centers['q'])
        assertEquals(PointF(100f, 169f), g.centers['a'])
        assertEquals(PointF(200f, 223f), g.centers['z'])
        assertEquals(100f, g.keyWidth, 0f)
        assertEquals(54f, g.keyHeight, 0f)
    }

    @Test
    fun tapsReportTheKeyUnderTheFinger() {
        tap(50f, 66f)
        tap(50f, 115f)
        tap(500f, 169f)
        tap(50f, 223f)
        tap(50f, 277f)
        tap(500f, 277f)
        tap(950f, 277f)
        assertEquals(listOf("key:1", "key:q", "key:g", "key:SHIFT", "key:NUMBERS", "key:SPACE", "key:ENTER"), events)
    }

    @Test
    fun tapsOutsideKeysSnapToTheNearest() {
        tap(5f, 169f)
        tap(995f, 169f)
        tap(500f, 5000f)
        assertEquals(listOf("key:a", "key:l", "key:SPACE"), events)
    }

    @Test
    fun keypadTapsEnterNumbers() {
        view.mode = Mode.NUMBERS
        for (y in listOf(206f, 141f, 76f)) for (x in listOf(250f, 500f, 750f)) tap(x, y)
        tap(500f, 271f)
        assertEquals("1234567890".map { "key:$it" }, events)
    }

    @Test
    fun keypadSideKeysWork() {
        view.mode = Mode.NUMBERS
        for (y in listOf(76f, 141f, 206f, 271f)) for (x in listOf(60f, 940f)) tap(x, y)
        assertEquals(
            listOf("key:+", "backspace", "key:-", "key:SPACE", "key:/", "key::", "key:LETTERS", "key:ENTER"), events
        )
    }

    @Test
    fun longPressEmitsThePopupCharacter() {
        down(50f, 115f)
        advanceTime(310)
        up()
        assertEquals(listOf("long:`"), events)
    }

    @Test
    fun longPressOnAKeyWithoutPopupIsATap() {
        view.mode = Mode.NUMBERS
        down(60f, 76f)
        advanceTime(1000)
        up()
        assertEquals(listOf("key:+"), events)
    }

    @Test
    fun longPressOnNumbersEmitsShiftedSymbols() {
        fun hold(x: Float, y: Float) {
            down(x, y)
            advanceTime(310)
            up()
        }
        val expected = "!@#$%^&*()".map { "long:$it" }
        for (i in 0 until 10) hold(50f + i * 100f, 66f)
        assertEquals(expected, events)
        events.clear()
        view.mode = Mode.NUMBERS
        for (y in listOf(206f, 141f, 76f)) for (x in listOf(250f, 500f, 750f)) hold(x, y)
        hold(500f, 271f)
        assertEquals(expected, events)
    }

    @Test
    fun backspaceRepeatsUntilReleased() {
        down(950f, 223f)
        assertEquals(1, events.size)
        advanceTime(390)
        assertEquals(1, events.size)
        advanceTime(120)
        assertEquals(4, events.size)
        up()
        advanceTime(1000)
        assertEquals(List(4) { "backspace" }, events)
    }

    @Test
    fun holdingSpaceOpensThePickerOnRelease() {
        down(500f, 277f)
        advanceTime(510)
        move(510f, 277f)
        assertTrue(events.isEmpty())
        up()
        assertEquals(listOf("spaceLong"), events)
    }

    @Test
    fun holdingThenDraggingSpaceMovesTheCursorOnly() {
        down(500f, 277f)
        advanceTime(1000)
        move(530f, 277f)
        move(615f, 277f)
        move(525f, 277f)
        up()
        assertEquals(listOf("cursor:2", "cursor:-2"), events)
    }

    @Test
    fun draggingSpaceMovesTheCursor() {
        down(500f, 277f)
        move(540f, 277f)
        move(560f, 277f)
        move(645f, 277f)
        move(555f, 277f)
        advanceTime(1000)
        up()
        assertEquals(listOf("cursor:2", "cursor:-2"), events)
    }

    @Test
    fun swipeReportsEveryPointAndTime() {
        down(50f, 115f)
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_MOVE, 100f, 115f, 0)
        event.addBatch(now + 20, 200f, 115f, 1f, 1f, 0)
        view.onTouchEvent(event)
        advanceTime(400)
        up()
        assertEquals(listOf("gesture"), events)
        assertEquals(listOf(50f, 100f, 200f), recorder.points.map { it.x })
        assertEquals(listOf(now, now + 10, now + 20), recorder.times.toList())
    }

    @Test
    fun smallMovementsRemainTaps() {
        down(50f, 115f)
        move(90f, 115f)
        up()
        assertEquals(listOf("key:q"), events)
    }

    @Test
    fun swipingRequiresLettersAndPermission() {
        view.swipeEnabled = false
        down(50f, 115f)
        move(500f, 115f)
        up()
        view.swipeEnabled = true
        down(50f, 66f)
        move(500f, 66f)
        up()
        assertEquals(listOf("key:q", "key:1"), events)
    }

    @Test
    fun cancelAndModeChangeDiscardTheTouch() {
        down(50f, 115f)
        send(MotionEvent.ACTION_CANCEL, 50f, 115f)
        down(50f, 115f)
        view.mode = Mode.NUMBERS
        up()
        assertTrue(events.isEmpty())
    }

    @Test
    fun secondFingerCommitsTheFirstKey() {
        down(50f, 115f)
        sendTwo(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 50f, 115f, 150f, 115f)
        assertEquals(listOf("key:q"), events)
        sendTwo(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 50f, 115f, 150f, 115f)
        up()
        assertEquals(listOf("key:q", "key:w"), events)
    }

    @Test
    fun secondFingerIsIgnoredDuringASwipe() {
        down(50f, 115f)
        move(300f, 115f)
        sendTwo(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 300f, 115f, 800f, 115f)
        assertTrue(events.isEmpty())
        up()
        assertEquals(listOf("gesture"), events)
    }

    @Test
    fun suggestionsRespondToTapsAndHolds() {
        view.suggestions = arrayOf("one", null, "three")
        tap(100f, 20f)
        tap(500f, 20f)
        tap(900f, 20f)
        down(900f, 20f)
        advanceTime(510)
        up()
        assertEquals(listOf("suggestion:0", "suggestion:2", "suggestionLong:2"), events)
    }

    @Test
    fun drawsSuggestionsAndCaseOfLetters() {
        view.suggestions = arrayOf("one", "two", null)
        val lower = drawnText()
        assertTrue(lower.containsAll(listOf("one", "two", "q", "123")))
        view.shiftState = ShiftState.ON
        val upper = drawnText()
        assertTrue("Q" in upper && "q" !in upper)
    }

    @Test
    fun drawsEveryVisualStateWithoutFailure() {
        for (action in listOf(
            EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_UNSPECIFIED
        )) {
            view.enterAction = action
            for (mode in Mode.entries) for (shift in ShiftState.entries) {
                view.mode = mode
                view.shiftState = shift
                assertTrue(drawnText().isNotEmpty())
            }
        }
        view.mode = Mode.LETTERS
        down(50f, 115f)
        advanceTime(310)
        assertTrue(drawnText().count { it == "`" } == 2)
        up()
        down(50f, 115f)
        move(500f, 115f)
        assertTrue(drawnText().isNotEmpty())
    }
}
