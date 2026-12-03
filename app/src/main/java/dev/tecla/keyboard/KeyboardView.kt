package dev.tecla.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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

/**
 * Draws the keys and turns touches into taps, swipes and long presses.
 *
 * Swipes work anywhere on the keyboard (like Fleksy): left = delete word, right = space,
 * up/down = change suggestion. Several fingers can type at the same time.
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
        fun onSwipe(direction: Swipe)
    }

    var listener: Listener? = null

    var keyboardLayout: KeyboardLayout? = null
        set(value) { field = value; cancelAll(); requestLayout(); invalidate() }

    var shiftState: ShiftState = ShiftState.OFF
        set(value) { if (field != value) { field = value; invalidate() } }

    var enterLabel: String = "⏎"
        set(value) { if (field != value) { field = value; invalidate() } }

    var spaceLabel: String = ""
        set(value) { if (field != value) { field = value; invalidate() } }

    var rowHeightPx: Float = 56f * resources.displayMetrics.density
        set(value) { if (field != value) { field = value; requestLayout() } }

    var hapticsEnabled = true
    var soundEnabled = false

    private val density = resources.displayMetrics.density
    private val gap = 3f * density
    private val corner = 7f * density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()

    private val keyWidth: Float get() = width / (keyboardLayout?.columns ?: 10f)

    // --- Touch tracking -------------------------------------------------------------------------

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
        val pressed = pointers.values.mapNotNull { if (it.consumed) null else it.key }.toSet()
        for (pk in layout.placedKeys) drawKey(canvas, pk, pk in pressed)
        popup?.let { drawPopup(canvas, it) }
    }

    private fun keyRect(pk: PlacedKey, out: RectF) {
        out.set(
            pk.left * keyWidth + gap, pk.top * rowHeightPx + gap,
            (pk.left + pk.width) * keyWidth - gap, (pk.top + pk.height) * rowHeightPx - gap,
        )
    }

    private fun drawKey(canvas: Canvas, pk: PlacedKey, pressed: Boolean) {
        val key = pk.key
        keyRect(pk, rect)
        keyPaint.color = when {
            pressed -> theme.pressedKey
            key.type == KeyType.SHIFT && shiftState != ShiftState.OFF -> theme.accent
            key.type == KeyType.CHAR || key.type == KeyType.SPACE -> theme.key
            else -> theme.specialKey
        }
        canvas.drawRoundRect(rect, corner, corner, keyPaint)

        val label = when (key.type) {
            KeyType.CHAR -> if (shiftState != ShiftState.OFF) key.label.uppercase() else key.label
            KeyType.SHIFT -> if (shiftState == ShiftState.LOCKED) "⇪" else "⇧"
            KeyType.ENTER -> enterLabel
            KeyType.SPACE -> spaceLabel
            else -> key.label
        }
        val isLetter = key.type == KeyType.CHAR && key.label.length == 1 && key.label[0].isLetter()
        textPaint.color = when {
            key.type == KeyType.SHIFT && shiftState != ShiftState.OFF -> theme.background
            key.type == KeyType.SPACE -> theme.secondaryText
            else -> theme.text
        }
        textPaint.typeface = if (key.type == KeyType.CHAR) Typeface.DEFAULT else Typeface.DEFAULT_BOLD
        textPaint.textSize = rowHeightPx * when {
            isLetter -> 0.44f
            key.type == KeyType.CHAR -> 0.40f
            key.type == KeyType.SPACE -> 0.26f
            label.length > 2 -> 0.28f
            else -> 0.38f
        }
        drawCentered(canvas, label, rect.centerX(), rect.centerY())

        // Small hint in the corner of keys with alternates.
        if (key.type == KeyType.CHAR && key.alternates.isNotEmpty() && !isLetter) {
            textPaint.color = theme.secondaryText
            textPaint.textSize = rowHeightPx * 0.2f
            drawCentered(canvas, key.alternates[0], rect.right - rowHeightPx * 0.16f, rect.top + rowHeightPx * 0.18f)
        }
    }

    private fun drawCentered(canvas: Canvas, text: String, cx: Float, cy: Float) {
        val fm = textPaint.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }

    private fun popupGeometry(p: Popup): RectF {
        val cellW = keyWidth
        val totalW = cellW * p.options.size
        var left = p.anchor.centerX * keyWidth - totalW / 2f
        left = left.coerceIn(0f, maxOf(0f, width - totalW))
        val top = maxOf(0f, p.anchor.top - 1f) * rowHeightPx
        return RectF(left, top, left + totalW, top + rowHeightPx)
    }

    private fun drawPopup(canvas: Canvas, p: Popup) {
        val area = popupGeometry(p)
        keyPaint.color = theme.popup
        keyPaint.setShadowLayer(6f * density, 0f, 2f * density, 0x66000000)
        canvas.drawRoundRect(area, corner, corner, keyPaint)
        keyPaint.clearShadowLayer()
        val cellW = area.width() / p.options.size
        p.options.forEachIndexed { i, option ->
            val cellLeft = area.left + i * cellW
            if (i == p.selected) {
                keyPaint.color = theme.accent
                rect.set(cellLeft + gap, area.top + gap, cellLeft + cellW - gap, area.bottom - gap)
                canvas.drawRoundRect(rect, corner, corner, keyPaint)
            }
            textPaint.color = if (i == p.selected) theme.background else theme.text
            textPaint.typeface = Typeface.DEFAULT
            textPaint.textSize = rowHeightPx * 0.42f
            val text = if (shiftState != ShiftState.OFF) option.uppercase() else option
            drawCentered(canvas, text, cellLeft + cellW / 2f, area.centerY())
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
        listener?.onSwipe(direction)
        if (direction == Swipe.LEFT) {
            // Keep the finger down after swiping left to keep deleting words.
            val repeat = object : Runnable {
                override fun run() {
                    listener?.onSwipe(Swipe.LEFT)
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
