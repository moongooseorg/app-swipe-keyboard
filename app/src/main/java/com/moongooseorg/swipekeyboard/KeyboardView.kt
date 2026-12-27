package com.moongooseorg.swipekeyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class KeyboardView(context: Context) : View(context) {

    interface Listener {
        fun onKey(key: Key)
        fun onLongPressText(text: String)
        fun onBackspace()
        fun onGesture(points: List<PointF>, times: LongArray)
        fun onSuggestion(index: Int)
        fun onSuggestionLongPress(index: Int)
        fun onCursorMove(steps: Int)
        fun onSpaceLongPress()
    }

    private class TrailPoint(val x: Float, val y: Float, val t: Long)

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val layouts = Mode.entries.associateWith { Layouts.build(it) }

    var mode = Mode.LETTERS
        set(value) {
            if (field != value) {
                field = value
                resetTouch()
                invalidate()
            }
        }

    var shiftState = ShiftState.OFF
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var enterAction = EditorInfo.IME_ACTION_UNSPECIFIED
        set(value) {
            field = value
            invalidate()
        }

    var suggestions: Array<String?> = arrayOfNulls(3)
        set(value) {
            field = value
            invalidate()
        }

    var swipeEnabled = true

    private val suggestionHeight = dp(44f)
    private var unitWidth = 0f
    private var letterRowHeight = dp(54f)

    private val colorBackground = 0xFF1B1B1D.toInt()
    private val colorKey = 0xFF3C3D40.toInt()
    private val colorKeyPressed = 0xFF55575B.toInt()
    private val colorFunction = 0xFF2A2B2E.toInt()
    private val colorFunctionPressed = 0xFF45474B.toInt()
    private val colorAccent = 0xFF8AB4F8.toInt()
    private val colorAccentPressed = 0xFFAECBFA.toInt()
    private val colorText = 0xFFE8EAED.toInt()
    private val colorHint = 0xFF9AA0A6.toInt()
    private val colorOnAccent = 0xFF202124.toInt()
    private val colorDivider = 0xFF3C4043.toInt()

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorText
        textAlign = Paint.Align.CENTER
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorHint
        textAlign = Paint.Align.CENTER
        textSize = dp(11f)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.8f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorAccent
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dividerPaint = Paint().apply {
        color = colorDivider
        strokeWidth = dp(1f)
    }

    private val tmpRect = RectF()
    private val iconPath = Path()

    private val handler = Handler(Looper.getMainLooper())

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }
    private val clickEffect = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)

    private var activeId = -1
    private var downKey: Key? = null
    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    private var longPressed = false
    private var spaceDragging = false
    private var spaceAnchorX = 0f
    private var spaceHeld = false
    private var suggestionIndex = -1
    private var suggestionLongFired = false
    private val gesturePoints = ArrayList<PointF>()
    private val gestureTimes = ArrayList<Long>()
    private val trail = ArrayList<TrailPoint>()

    private val longPressRunnable = Runnable {
        val key = downKey
        if (key?.popup != null && !swiping) {
            longPressed = true
            haptic()
            invalidate()
        }
    }

    private val repeatRunnable = object : Runnable {
        override fun run() {
            listener?.onBackspace()
            handler.postDelayed(this, 50)
        }
    }

    private val spaceHoldRunnable = Runnable {
        if (!spaceDragging && downKey?.type == KeyType.SPACE) {
            spaceHeld = true
            haptic()
        }
    }

    private val suggestionLongRunnable = Runnable {
        val idx = suggestionIndex
        if (idx >= 0 && suggestions[idx] != null) {
            suggestionLongFired = true
            haptic()
            listener?.onSuggestionLongPress(idx)
        }
    }

    fun letterGeometry(): KeyGeometry {
        val centers = HashMap<Char, PointF>()
        layouts.getValue(Mode.LETTERS).forEach { row ->
            row.keys.filter { it.isLetter }.forEach { centers[it.output[0]] = PointF(it.rect.centerX(), it.rect.centerY()) }
        }
        return KeyGeometry(centers, unitWidth, letterRowHeight)
    }

    private fun rowsHeight(): Float = layouts.getValue(Mode.LETTERS).sumOf { it.heightDp.toDouble() }.toFloat() * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (suggestionHeight + rowsHeight()).toInt() + paddingBottom
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        unitWidth = w / 10f
        layouts.values.forEach { rows ->
            var y = suggestionHeight
            rows.forEach { row ->
                val rowHeight = dp(row.heightDp)
                var x = row.padStart * unitWidth
                row.keys.forEach { key ->
                    val kw = key.weight * unitWidth
                    key.rect.set(x, y, x + kw, y + rowHeight)
                    x += kw
                }
                y += rowHeight
            }
        }
        letterRowHeight = dp(54f)
    }

    private fun keyAt(x: Float, y: Float): Key? {
        val rows = layouts.getValue(mode)
        if (rows.isEmpty()) return null
        val row = rows.firstOrNull { y < it.keys.first().rect.bottom } ?: rows.last()
        return row.keys.minByOrNull { k ->
            when {
                x < k.rect.left -> k.rect.left - x
                x > k.rect.right -> x - k.rect.right
                else -> 0f
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(event.getPointerId(0), event.getX(0), event.getY(0), event.eventTime)
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (activeId != -1 && (swiping || spaceDragging || spaceHeld || longPressed || suggestionIndex >= 0)) return true
                if (activeId != -1) release(true)
                val i = event.actionIndex
                begin(event.getPointerId(i), event.getX(i), event.getY(i), event.eventTime)
            }
            MotionEvent.ACTION_MOVE -> {
                val i = event.findPointerIndex(activeId)
                if (i >= 0) move(event, i)
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                if (event.getPointerId(event.actionIndex) == activeId) release(true)
            }
            MotionEvent.ACTION_CANCEL -> release(false)
        }
        return true
    }

    private fun begin(id: Int, x: Float, y: Float, time: Long) {
        handler.removeCallbacksAndMessages(null)
        activeId = id
        downX = x
        downY = y
        swiping = false
        longPressed = false
        spaceDragging = false
        spaceHeld = false
        suggestionLongFired = false
        gesturePoints.clear()
        gestureTimes.clear()
        trail.clear()

        if (y < suggestionHeight) {
            suggestionIndex = (x / (width / 3f)).toInt().coerceIn(0, 2)
            downKey = null
            if (suggestions[suggestionIndex] != null) handler.postDelayed(suggestionLongRunnable, 500)
            invalidate()
            return
        }

        suggestionIndex = -1
        val key = keyAt(x, y) ?: return
        downKey = key
        haptic()
        when (key.type) {
            KeyType.BACKSPACE -> {
                listener?.onBackspace()
                handler.postDelayed(repeatRunnable, 400)
            }
            KeyType.SPACE -> handler.postDelayed(spaceHoldRunnable, 500)
            KeyType.CHAR -> if (key.popup != null) handler.postDelayed(longPressRunnable, 300)
            else -> Unit
        }
        if (canSwipe(key)) addPoint(x, y, time)
        invalidate()
    }

    private fun canSwipe(key: Key) = key.isLetter && mode == Mode.LETTERS && swipeEnabled

    private fun move(event: MotionEvent, i: Int) {
        val key = downKey ?: return
        val x = event.getX(i)
        val y = event.getY(i)

        if (key.type == KeyType.SPACE) {
            if (!spaceDragging && abs(x - downX) > unitWidth * (if (spaceHeld) 0.25f else 0.5f)) {
                spaceDragging = true
                handler.removeCallbacks(spaceHoldRunnable)
                spaceAnchorX = x
            }
            if (spaceDragging) {
                val step = unitWidth * 0.4f
                var steps = 0
                while (x - spaceAnchorX >= step) {
                    steps++
                    spaceAnchorX += step
                }
                while (spaceAnchorX - x >= step) {
                    steps--
                    spaceAnchorX -= step
                }
                if (steps != 0) listener?.onCursorMove(steps)
            }
            return
        }

        if (!canSwipe(key) || longPressed) return
        for (h in 0 until event.historySize) {
            addPoint(event.getHistoricalX(i, h), event.getHistoricalY(i, h), event.getHistoricalEventTime(h))
        }
        addPoint(x, y, event.eventTime)
        if (!swiping && hypot(x - downX, y - downY) > unitWidth * 0.45f) {
            swiping = true
            handler.removeCallbacks(longPressRunnable)
        }
        if (swiping) postInvalidateOnAnimation()
    }

    private fun addPoint(x: Float, y: Float, t: Long) {
        gesturePoints.add(PointF(x, y))
        gestureTimes.add(t)
        trail.add(TrailPoint(x, y, t))
    }

    private fun release(commit: Boolean) {
        handler.removeCallbacksAndMessages(null)
        val key = downKey
        val sIdx = suggestionIndex
        val wasSwiping = swiping
        val wasLong = longPressed
        val wasSpaceDragged = spaceDragging
        val wasSpaceHeld = spaceHeld
        val sLongFired = suggestionLongFired
        val points = ArrayList(gesturePoints)
        val times = gestureTimes.toLongArray()
        resetTouch()

        if (!commit) return
        val l = listener ?: return
        when {
            sIdx >= 0 -> if (!sLongFired && suggestions[sIdx] != null) l.onSuggestion(sIdx)
            wasSwiping -> l.onGesture(points, times)
            wasLong && key?.popup != null -> l.onLongPressText(key.popup)
            wasSpaceDragged -> Unit
            wasSpaceHeld -> l.onSpaceLongPress()
            key != null && key.type != KeyType.BACKSPACE -> l.onKey(key)
        }
    }

    private fun resetTouch() {
        handler.removeCallbacksAndMessages(null)
        activeId = -1
        downKey = null
        suggestionIndex = -1
        swiping = false
        longPressed = false
        spaceDragging = false
        spaceHeld = false
        suggestionLongFired = false
        gesturePoints.clear()
        gestureTimes.clear()
        trail.clear()
        invalidate()
    }

    private fun haptic() {
        val v = vibrator ?: return
        if (v.hasVibrator()) v.vibrate(clickEffect)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(colorBackground)
        drawSuggestions(canvas)
        layouts.getValue(mode).forEach { row -> row.keys.forEach { drawKey(canvas, it) } }
        drawTrail(canvas)
        drawPreview(canvas)
    }

    private fun drawSuggestions(canvas: Canvas) {
        val slot = width / 3f
        for (i in 0 until 3) {
            val word = suggestions[i] ?: continue
            if (suggestionIndex == i) {
                keyPaint.color = colorFunction
                tmpRect.set(i * slot + dp(4f), dp(4f), (i + 1) * slot - dp(4f), suggestionHeight - dp(4f))
                canvas.drawRoundRect(tmpRect, dp(8f), dp(8f), keyPaint)
            }
            textPaint.color = colorText
            textPaint.typeface = if (i == 1) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textPaint.textSize = dp(17f)
            val maxWidth = slot - dp(16f)
            while (textPaint.measureText(word) > maxWidth && textPaint.textSize > dp(10f)) {
                textPaint.textSize -= dp(1f)
            }
            val cy = suggestionHeight / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(word, i * slot + slot / 2f, cy, textPaint)
        }
        for (i in 1 until 3) {
            if (suggestions[i - 1] != null && suggestions[i] != null) {
                val x = i * slot
                canvas.drawLine(x, suggestionHeight * 0.3f, x, suggestionHeight * 0.7f, dividerPaint)
            }
        }
        textPaint.typeface = Typeface.DEFAULT
    }

    private fun isPressed(key: Key) = key === downKey && !swiping && !spaceDragging

    private fun drawKey(canvas: Canvas, key: Key) {
        val r = tmpRect
        r.set(key.rect)
        r.inset(dp(3f), dp(4f))
        val pressed = isPressed(key)
        keyPaint.color = when (key.type) {
            KeyType.CHAR, KeyType.SPACE -> if (pressed) colorKeyPressed else colorKey
            KeyType.ENTER -> if (pressed) colorAccentPressed else colorAccent
            else -> if (pressed) colorFunctionPressed else colorFunction
        }
        canvas.drawRoundRect(r, dp(7f), dp(7f), keyPaint)

        val cx = r.centerX()
        val cy = r.centerY()
        val s = min(r.width(), r.height()) * 0.42f
        when (key.type) {
            KeyType.CHAR -> {
                val label = if (key.isLetter && shiftState != ShiftState.OFF) key.label.uppercase() else key.label
                textPaint.color = colorText
                textPaint.textSize = if (mode == Mode.NUMBERS) dp(28f) else if (key.isLetter) dp(22f) else dp(20f)
                canvas.drawText(label, cx, cy - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
                key.popup?.let { canvas.drawText(it, r.right - dp(8f), r.top + dp(13f), hintPaint) }
            }
            KeyType.NUMBERS, KeyType.LETTERS -> {
                textPaint.color = colorText
                textPaint.textSize = dp(15f)
                canvas.drawText(key.label, cx, cy - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
            }
            KeyType.SHIFT -> drawShift(canvas, cx, cy, s)
            KeyType.BACKSPACE -> drawBackspace(canvas, cx, cy, s)
            KeyType.ENTER -> drawEnter(canvas, cx, cy, s)
            KeyType.SPACE -> if (key.label.isNotEmpty()) {
                textPaint.color = colorHint
                textPaint.textSize = dp(12f)
                canvas.drawText(key.label, cx, cy - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
            }
        }
    }

    private fun drawShift(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        iconPaint.color = colorText
        iconPath.reset()
        iconPath.moveTo(cx, cy - s / 2f)
        iconPath.lineTo(cx + s / 2f, cy)
        iconPath.lineTo(cx + s / 4f, cy)
        iconPath.lineTo(cx + s / 4f, cy + s / 2.5f)
        iconPath.lineTo(cx - s / 4f, cy + s / 2.5f)
        iconPath.lineTo(cx - s / 4f, cy)
        iconPath.lineTo(cx - s / 2f, cy)
        iconPath.close()
        if (shiftState != ShiftState.OFF) {
            iconPaint.style = Paint.Style.FILL_AND_STROKE
            canvas.drawPath(iconPath, iconPaint)
            iconPaint.style = Paint.Style.STROKE
        } else {
            canvas.drawPath(iconPath, iconPaint)
        }
        if (shiftState == ShiftState.LOCKED) {
            val y = cy + s / 2.5f + dp(4f)
            canvas.drawLine(cx - s / 4f, y, cx + s / 4f, y, iconPaint)
        }
    }

    private fun drawBackspace(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        iconPaint.color = colorText
        iconPath.reset()
        iconPath.moveTo(cx - s / 2f, cy)
        iconPath.lineTo(cx - s / 5f, cy - s / 3f)
        iconPath.lineTo(cx + s / 2f, cy - s / 3f)
        iconPath.lineTo(cx + s / 2f, cy + s / 3f)
        iconPath.lineTo(cx - s / 5f, cy + s / 3f)
        iconPath.close()
        canvas.drawPath(iconPath, iconPaint)
        val xc = cx + s / 8f
        val d = s / 7f
        canvas.drawLine(xc - d, cy - d, xc + d, cy + d, iconPaint)
        canvas.drawLine(xc - d, cy + d, xc + d, cy - d, iconPaint)
    }

    private fun drawEnter(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        iconPaint.color = colorOnAccent
        iconPath.reset()
        when (enterAction) {
            EditorInfo.IME_ACTION_SEARCH -> {
                val r = s / 3f
                val ccx = cx - s / 10f
                val ccy = cy - s / 10f
                canvas.drawCircle(ccx, ccy, r, iconPaint)
                canvas.drawLine(ccx + r * 0.707f, ccy + r * 0.707f, cx + s / 2.5f, cy + s / 2.5f, iconPaint)
                return
            }
            EditorInfo.IME_ACTION_DONE -> {
                iconPath.moveTo(cx - s / 2.5f, cy)
                iconPath.lineTo(cx - s / 10f, cy + s / 3.5f)
                iconPath.lineTo(cx + s / 2.5f, cy - s / 3.5f)
            }
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_SEND -> {
                iconPath.moveTo(cx - s / 2f, cy)
                iconPath.lineTo(cx + s / 2f, cy)
                iconPath.moveTo(cx + s / 8f, cy - s / 3f)
                iconPath.lineTo(cx + s / 2f, cy)
                iconPath.lineTo(cx + s / 8f, cy + s / 3f)
            }
            else -> {
                iconPath.moveTo(cx + s / 2f, cy - s / 3f)
                iconPath.lineTo(cx + s / 2f, cy + s / 6f)
                iconPath.lineTo(cx - s / 2f, cy + s / 6f)
                iconPath.moveTo(cx - s / 4.5f, cy - s / 9f)
                iconPath.lineTo(cx - s / 2f, cy + s / 6f)
                iconPath.lineTo(cx - s / 4.5f, cy + s / 2.2f)
            }
        }
        canvas.drawPath(iconPath, iconPaint)
    }

    private fun drawTrail(canvas: Canvas) {
        if (!swiping || trail.size < 2) return
        val now = SystemClock.uptimeMillis()
        var stillVisible = false
        for (i in 1 until trail.size) {
            val a = trail[i - 1]
            val b = trail[i]
            val age = now - b.t
            if (age > TRAIL_MS) continue
            stillVisible = true
            val frac = 1f - age.toFloat() / TRAIL_MS
            trailPaint.strokeWidth = dp(2f) + dp(5f) * frac
            trailPaint.alpha = (255 * max(0.15f, frac)).toInt()
            canvas.drawLine(a.x, a.y, b.x, b.y, trailPaint)
        }
        if (stillVisible) postInvalidateOnAnimation()
    }

    private fun drawPreview(canvas: Canvas) {
        val key = downKey ?: return
        if (swiping || key.type != KeyType.CHAR) return
        val text = if (longPressed) key.popup ?: return else {
            if (key.isLetter && shiftState != ShiftState.OFF) key.label.uppercase() else key.label
        }
        val kw = key.rect.width()
        val bw = max(kw * 1.1f, dp(44f))
        val bh = letterRowHeight * 1.05f
        var left = key.rect.centerX() - bw / 2f
        left = left.coerceIn(0f, width - bw)
        val bottom = key.rect.top + dp(2f)
        val top = max(0f, bottom - bh)
        tmpRect.set(left, top, left + bw, top + bh)
        keyPaint.color = if (longPressed) colorAccent else colorKeyPressed
        canvas.drawRoundRect(tmpRect, dp(10f), dp(10f), keyPaint)
        textPaint.color = if (longPressed) colorOnAccent else colorText
        textPaint.textSize = dp(28f)
        canvas.drawText(text, tmpRect.centerX(), tmpRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
    }

    companion object {
        private const val TRAIL_MS = 350L
    }
}
