package dev.tecla.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.tecla.engine.Key
import dev.tecla.engine.KeyType
import dev.tecla.engine.KeyboardLayout
import dev.tecla.engine.PlacedKey
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

/**
 * Draws the keys (Fleksy style: no key shapes, just big letters on light bands) and turns
 * touches into taps, swipes and long presses.
 *
 * Swipes work anywhere on the keyboard: left = delete word, right = space, up/down = change
 * suggestion. Swiping left/right on the space bar changes language. Several fingers can type
 * at the same time.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private var theme: KeyboardTheme) : View(context) {

    enum class Swipe { LEFT, RIGHT, UP, DOWN }

    interface Listener {
        /** A key was tapped. [x] and [y] are in key units/row units (where the finger touched). */
        fun onKeyTap(key: Key, x: Float, y: Float)
        /** A character was chosen from the long-press popup. */
        fun onAlternate(text: String, key: PlacedKey)
        fun onDeleteKey()
        /** A swipe. [onSpace] is true when it started on the space bar. */
        fun onSwipe(direction: Swipe, onSpace: Boolean)
    }

    var listener: Listener? = null

    var keyboardLayout: KeyboardLayout? = null
        set(value) { field = value; cancelAll(); requestLayout(); invalidate() }

    var shiftState: ShiftState = ShiftState.OFF
        set(value) { if (field != value) { field = value; invalidate() } }

    /** Text for the enter key; "⏎" draws the return arrow. */
    var enterLabel: String = "⏎"
        set(value) { if (field != value) { field = value; invalidate() } }

    /** Pieces of the space bar label; the Boolean marks the current language (drawn darker). */
    var spaceSegments: List<Pair<String, Boolean>> = emptyList()
        set(value) { if (field != value) { field = value; invalidate() } }

    /** Shows a small "AC ⊗" on the space bar when autocorrection is off for this field. */
    var autocorrectOff: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }

    var rowHeightPx: Float = 62f * resources.displayMetrics.density
        set(value) { if (field != value) { field = value; requestLayout() } }

    var hapticsEnabled = true
    var soundEnabled = false

    private val density = resources.displayMetrics.density
    private val corner = 10f * density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val path = Path()

    private val keyWidth: Float get() = width / (keyboardLayout?.columns ?: 10f)

    // --- Touch tracking state -------------------------------------------------------------------

    private inner class Pointer(val id: Int, val downX: Float, val downY: Float, val key: PlacedKey?) {
        /** Already handled (swipe fired, tap fired early, ...): ignore the rest of this touch. */
        var consumed = false
        var longPress: Runnable? = null
        var repeat: Runnable? = null
    }

    private class Popup(val pointerId: Int, val anchor: PlacedKey, val options: List<String>, var selected: Int = 0)

    private val pointers = HashMap<Int, Pointer>()
    private var popup: Popup? = null

    fun setTheme(theme: KeyboardTheme) { this.theme = theme; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val rows = keyboardLayout?.rowCount ?: 4
        setMeasuredDimension(w, (rowHeightPx * rows).toInt() + paddingBottom)
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(theme.background)
        val layout = keyboardLayout ?: return
        drawBands(canvas, layout)
        val pressed = pointers.values.mapNotNull { if (it.consumed) null else it.key }.toSet()
        for (pk in layout.placedKeys) if (pk !in pressed) drawKey(canvas, pk, pressed = false)
        // Pressed keys last, so the bubble goes over the neighbours.
        for (pk in pressed) drawKey(canvas, pk, pressed = true)
        popup?.let { drawPopup(canvas, it) }
    }

    /** Light band behind the 2nd row, and behind the space bar in the last row. */
    private fun drawBands(canvas: Canvas, layout: KeyboardLayout) {
        fillPaint.color = theme.band
        for (row in 1 until layout.rowCount - 1 step 2) {
            canvas.drawRect(0f, row * rowHeightPx, width.toFloat(), (row + 1) * rowHeightPx, fillPaint)
        }
        layout.placedKeys.filter { it.key.type == KeyType.SPACE }.forEach { pk ->
            canvas.drawRect(pk.left * keyWidth, pk.top * rowHeightPx, (pk.left + pk.width) * keyWidth, (pk.top + 1) * rowHeightPx, fillPaint)
        }
    }

    private fun keyRect(pk: PlacedKey, out: RectF) {
        out.set(pk.left * keyWidth, pk.top * rowHeightPx, (pk.left + pk.width) * keyWidth, (pk.top + pk.height) * rowHeightPx)
    }

    private fun drawKey(canvas: Canvas, pk: PlacedKey, pressed: Boolean) {
        val key = pk.key
        keyRect(pk, rect)
        val cx = rect.centerX()
        val cy = rect.centerY()
        var scale = 1f

        if (pressed) {
            fillPaint.color = theme.bubble
            if (key.type == KeyType.SPACE) {
                canvas.drawRoundRect(rect.left + 4 * density, rect.top + 6 * density, rect.right - 4 * density, rect.bottom - 6 * density, corner, corner, fillPaint)
            } else {
                canvas.drawCircle(cx, cy, rowHeightPx * 0.52f, fillPaint)
                if (key.type == KeyType.CHAR) scale = 1.4f
            }
        }

        when (key.type) {
            KeyType.CHAR -> {
                val label = if (shiftState != ShiftState.OFF) key.label.uppercase() else key.label
                val isLetter = key.label.length == 1 && key.label[0].isLetter()
                val isEmoji = key.label.codePointAt(0) > 0x2000 && !isLetter
                textPaint.color = theme.text
                textPaint.typeface = Typeface.DEFAULT
                textPaint.textSize = rowHeightPx * scale * when {
                    isEmoji -> 0.42f
                    isLetter -> 0.50f
                    else -> 0.46f
                }
                drawCentered(canvas, label, cx, cy)
                // "…" above keys that hide punctuation behind a long press (the period key).
                if (!isLetter && key.alternates.isNotEmpty() && !pressed && key.label == ".") drawDots(canvas, cx, rect.top + rowHeightPx * 0.12f)
            }
            KeyType.SHIFT -> drawShift(canvas, cx, cy)
            KeyType.DELETE -> drawDelete(canvas, cx, cy)
            KeyType.ENTER -> if (enterLabel == "⏎") drawEnter(canvas, cx, cy) else drawLabel(canvas, enterLabel, cx, cy, theme.text, 0.36f)
            KeyType.SPACE -> drawSpace(canvas, cx, cy)
            KeyType.SYMBOLS, KeyType.LETTERS -> drawLabel(canvas, key.label, cx, cy, theme.text, 0.32f, bold = true)
            KeyType.MORE_SYMBOLS -> drawLabel(canvas, key.label, cx, cy, theme.secondaryText, 0.28f, bold = true)
            KeyType.EMOJI -> drawSmiley(canvas, cx, cy)
            KeyType.VOICE -> drawMic(canvas, cx, cy)
        }
    }

    private fun drawLabel(canvas: Canvas, text: String, cx: Float, cy: Float, color: Int, size: Float, bold: Boolean = false) {
        textPaint.color = color
        textPaint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textPaint.textSize = rowHeightPx * size
        drawCentered(canvas, text, cx, cy)
    }

    private fun drawCentered(canvas: Canvas, text: String, cx: Float, cy: Float) {
        val fm = textPaint.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }

    private fun drawDots(canvas: Canvas, cx: Float, y: Float) {
        fillPaint.color = theme.secondaryText
        val r = rowHeightPx * 0.018f
        for (i in -1..1) canvas.drawCircle(cx + i * r * 3.2f, y, r, fillPaint)
    }

    /** Block arrow; dark when active, grey when off, with a bar under it when locked. */
    private fun drawShift(canvas: Canvas, cx: Float, cy: Float) {
        val s = rowHeightPx * 0.34f
        val color = if (shiftState == ShiftState.OFF) theme.secondaryText else theme.text
        path.reset()
        path.moveTo(cx, cy - s * 0.55f)
        path.lineTo(cx + s * 0.55f, cy + s * 0.02f)
        path.lineTo(cx + s * 0.24f, cy + s * 0.02f)
        path.lineTo(cx + s * 0.24f, cy + s * 0.45f)
        path.lineTo(cx - s * 0.24f, cy + s * 0.45f)
        path.lineTo(cx - s * 0.24f, cy + s * 0.02f)
        path.lineTo(cx - s * 0.55f, cy + s * 0.02f)
        path.close()
        fillPaint.color = color
        strokePaint.color = color
        strokePaint.strokeWidth = rowHeightPx * 0.04f
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, strokePaint)
        if (shiftState == ShiftState.LOCKED) {
            canvas.drawRect(cx - s * 0.4f, cy + s * 0.62f, cx + s * 0.4f, cy + s * 0.74f, fillPaint)
        }
    }

    /** Grey tag shape with a white cross. */
    private fun drawDelete(canvas: Canvas, cx: Float, cy: Float) {
        val w = rowHeightPx * 0.5f
        val h = rowHeightPx * 0.32f
        val left = cx - w / 2f
        path.reset()
        path.moveTo(left, cy)
        path.lineTo(left + h * 0.5f, cy - h / 2f)
        path.lineTo(cx + w / 2f, cy - h / 2f)
        path.lineTo(cx + w / 2f, cy + h / 2f)
        path.lineTo(left + h * 0.5f, cy + h / 2f)
        path.close()
        fillPaint.color = theme.secondaryText
        strokePaint.color = theme.secondaryText
        strokePaint.strokeWidth = rowHeightPx * 0.04f
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, strokePaint)
        val xc = cx + w * 0.1f
        val d = h * 0.2f
        strokePaint.color = theme.background
        strokePaint.strokeWidth = rowHeightPx * 0.045f
        canvas.drawLine(xc - d, cy - d, xc + d, cy + d, strokePaint)
        canvas.drawLine(xc - d, cy + d, xc + d, cy - d, strokePaint)
    }

    /** Bold return arrow. */
    private fun drawEnter(canvas: Canvas, cx: Float, cy: Float) {
        val s = rowHeightPx * 0.36f
        strokePaint.color = theme.text
        strokePaint.strokeWidth = rowHeightPx * 0.085f
        path.reset()
        path.moveTo(cx + s * 0.45f, cy - s * 0.5f)
        path.lineTo(cx + s * 0.45f, cy + s * 0.08f)
        path.lineTo(cx - s * 0.2f, cy + s * 0.08f)
        canvas.drawPath(path, strokePaint)
        path.reset()
        path.moveTo(cx - s * 0.6f, cy + s * 0.08f)
        path.lineTo(cx - s * 0.12f, cy - s * 0.36f)
        path.lineTo(cx - s * 0.12f, cy + s * 0.52f)
        path.close()
        fillPaint.color = theme.text
        strokePaint.strokeWidth = rowHeightPx * 0.04f
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, strokePaint)
    }

    private fun drawSmiley(canvas: Canvas, cx: Float, cy: Float) {
        val r = rowHeightPx * 0.2f
        strokePaint.color = theme.text
        strokePaint.strokeWidth = rowHeightPx * 0.05f
        canvas.drawCircle(cx, cy, r, strokePaint)
        fillPaint.color = theme.text
        canvas.drawCircle(cx - r * 0.38f, cy - r * 0.25f, r * 0.13f, fillPaint)
        canvas.drawCircle(cx + r * 0.38f, cy - r * 0.25f, r * 0.13f, fillPaint)
        rect.set(cx - r * 0.5f, cy - r * 0.35f, cx + r * 0.5f, cy + r * 0.55f)
        canvas.drawArc(rect, 20f, 140f, false, strokePaint)
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float) {
        val r = rowHeightPx * 0.2f
        strokePaint.color = theme.text
        strokePaint.strokeWidth = rowHeightPx * 0.045f
        rect.set(cx - r * 0.38f, cy - r, cx + r * 0.38f, cy + r * 0.25f)
        canvas.drawRoundRect(rect, r * 0.38f, r * 0.38f, strokePaint)
        rect.set(cx - r * 0.7f, cy - r * 0.6f, cx + r * 0.7f, cy + r * 0.6f)
        canvas.drawArc(rect, 0f, 180f, false, strokePaint)
        canvas.drawLine(cx, cy + r * 0.6f, cx, cy + r, strokePaint)
        canvas.drawLine(cx - r * 0.4f, cy + r, cx + r * 0.4f, cy + r, strokePaint)
    }

    /** "◀ EN · ES · CA ▶" with the current language darker. */
    private fun drawSpace(canvas: Canvas, cx: Float, cy: Float) {
        textPaint.textSize = rowHeightPx * 0.27f
        textPaint.typeface = Typeface.DEFAULT
        val total = spaceSegments.sumOf { textPaint.measureText(it.first).toDouble() }.toFloat()
        var x = cx - total / 2f
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        textPaint.textAlign = Paint.Align.LEFT
        for ((text, current) in spaceSegments) {
            textPaint.color = if (current) theme.text else theme.secondaryText
            canvas.drawText(text, x, baseline, textPaint)
            x += textPaint.measureText(text)
        }
        textPaint.textAlign = Paint.Align.CENTER
        if (autocorrectOff) {
            val ax = rect.right - rowHeightPx * 0.28f
            val ay = rect.bottom - rowHeightPx * 0.2f
            drawLabel(canvas, "AC", ax, ay, theme.secondaryText, 0.17f)
            fillPaint.color = theme.secondaryText
            canvas.drawCircle(ax + rowHeightPx * 0.13f, ay + rowHeightPx * 0.06f, rowHeightPx * 0.06f, fillPaint)
            strokePaint.color = theme.background
            strokePaint.strokeWidth = rowHeightPx * 0.018f
            val d = rowHeightPx * 0.025f
            val xx = ax + rowHeightPx * 0.13f
            val yy = ay + rowHeightPx * 0.06f
            canvas.drawLine(xx - d, yy - d, xx + d, yy + d, strokePaint)
            canvas.drawLine(xx - d, yy + d, xx + d, yy - d, strokePaint)
        }
    }

    private fun popupGeometry(p: Popup): RectF {
        val cellW = min(keyWidth, rowHeightPx * 0.9f)
        val totalW = cellW * p.options.size
        var left = p.anchor.centerX * keyWidth - totalW / 2f
        left = left.coerceIn(0f, maxOf(0f, width - totalW))
        val top = maxOf(0f, p.anchor.top - 1f) * rowHeightPx
        return RectF(left, top + rowHeightPx * 0.08f, left + totalW, top + rowHeightPx * 0.92f)
    }

    private fun drawPopup(canvas: Canvas, p: Popup) {
        val area = popupGeometry(p)
        fillPaint.color = theme.pill
        fillPaint.setShadowLayer(6f * density, 0f, 2f * density, 0x55000000)
        canvas.drawRoundRect(area, corner, corner, fillPaint)
        fillPaint.clearShadowLayer()
        val cellW = area.width() / p.options.size
        p.options.forEachIndexed { i, option ->
            val ccx = area.left + i * cellW + cellW / 2f
            if (i == p.selected) {
                fillPaint.color = theme.bubble
                canvas.drawCircle(ccx, area.centerY(), min(cellW, area.height()) * 0.5f, fillPaint)
            }
            val text = if (shiftState != ShiftState.OFF) option.uppercase() else option
            drawLabel(canvas, text, ccx, area.centerY(), theme.text, if (text.length > 1) 0.3f else 0.42f)
        }
    }

    // --- Touch handling -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val layout = keyboardLayout ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                onPointerDown(layout, event.getPointerId(index), event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) onPointerMove(event.getPointerId(i), event.getX(i), event.getY(i))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                onPointerUp(event.getPointerId(event.actionIndex))
            }
            MotionEvent.ACTION_CANCEL -> cancelAll()
        }
        invalidate()
        return true
    }

    private fun onPointerDown(layout: KeyboardLayout, id: Int, x: Float, y: Float) {
        if (popup != null) return
        // Fast two-thumb typing: a new finger lands before the previous one is lifted.
        // Treat the previous touches as finished taps right now so the order is preserved.
        for (other in pointers.values) {
            if (!other.consumed) {
                cancelCallbacks(other)
                other.consumed = true
                if (other.key?.key?.type != KeyType.DELETE) fireTap(other)
            }
        }
        val pk = layout.keyAt(x / keyWidth, y / rowHeightPx)
        val pointer = Pointer(id, x, y, pk)
        pointers[id] = pointer
        feedback()

        val key = pk?.key ?: return
        if (key.type == KeyType.DELETE) {
            listener?.onDeleteKey()
            val repeat = object : Runnable {
                override fun run() {
                    listener?.onDeleteKey()
                    mainHandler.postDelayed(this, DELETE_REPEAT_MS)
                }
            }
            pointer.repeat = repeat
            mainHandler.postDelayed(repeat, LONG_PRESS_MS)
        } else if (key.type == KeyType.CHAR && key.alternates.isNotEmpty()) {
            val longPress = Runnable {
                if (!pointer.consumed && pointers[id] === pointer) {
                    pointer.consumed = true
                    popup = Popup(id, pk, key.alternates)
                    feedback()
                    invalidate()
                }
            }
            pointer.longPress = longPress
            mainHandler.postDelayed(longPress, LONG_PRESS_MS)
        }
    }

    private fun onPointerMove(id: Int, x: Float, y: Float) {
        val p = popup
        if (p != null && p.pointerId == id) {
            val area = popupGeometry(p)
            val cellW = area.width() / p.options.size
            val idx = floor((x - area.left) / cellW).toInt().coerceIn(0, p.options.size - 1)
            if (idx != p.selected) { p.selected = idx; invalidate() }
            return
        }
        val pointer = pointers[id] ?: return
        if (pointer.consumed || pointer.key?.key?.type == KeyType.DELETE) return
        val dx = x - pointer.downX
        val dy = y - pointer.downY
        val threshold = maxOf(keyWidth * SWIPE_THRESHOLD_KEYS, 24f * density)
        if (hypot(dx, dy) < threshold) return

        cancelCallbacks(pointer)
        pointer.consumed = true
        val direction = if (abs(dx) >= abs(dy)) {
            if (dx > 0) Swipe.RIGHT else Swipe.LEFT
        } else {
            if (dy > 0) Swipe.DOWN else Swipe.UP
        }
        val onSpace = pointer.key?.key?.type == KeyType.SPACE
        listener?.onSwipe(direction, onSpace)
        if (direction == Swipe.LEFT && !onSpace) {
            // Keep the finger down after swiping left to keep deleting words.
            val repeat = object : Runnable {
                override fun run() {
                    listener?.onSwipe(Swipe.LEFT, false)
                    feedback()
                    mainHandler.postDelayed(this, WORD_DELETE_REPEAT_MS)
                }
            }
            pointer.repeat = repeat
            mainHandler.postDelayed(repeat, WORD_DELETE_FIRST_REPEAT_MS)
        }
    }

    private fun onPointerUp(id: Int) {
        val pointer = pointers.remove(id)
        val p = popup
        if (p != null && p.pointerId == id) {
            popup = null
            listener?.onAlternate(p.options[p.selected], p.anchor)
        }
        if (pointer == null) return
        cancelCallbacks(pointer)
        if (!pointer.consumed && pointer.key?.key?.type != KeyType.DELETE) fireTap(pointer)
    }

    private fun fireTap(pointer: Pointer) {
        val pk = pointer.key ?: return
        listener?.onKeyTap(pk.key, pointer.downX / keyWidth, pointer.downY / rowHeightPx)
    }

    private fun cancelCallbacks(pointer: Pointer) {
        pointer.longPress?.let { mainHandler.removeCallbacks(it) }
        pointer.repeat?.let { mainHandler.removeCallbacks(it) }
        pointer.longPress = null
        pointer.repeat = null
    }

    private fun cancelAll() {
        pointers.values.forEach { cancelCallbacks(it) }
        pointers.clear()
        popup = null
    }

    private fun feedback() {
        if (hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (soundEnabled) audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, -1f)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelAll()
    }

    companion object {
        private const val LONG_PRESS_MS = 350L
        private const val DELETE_REPEAT_MS = 50L
        private const val WORD_DELETE_FIRST_REPEAT_MS = 450L
        private const val WORD_DELETE_REPEAT_MS = 300L
        /** How far (in key widths) the finger must travel to count as a swipe. */
        private const val SWIPE_THRESHOLD_KEYS = 0.9f
    }
}
