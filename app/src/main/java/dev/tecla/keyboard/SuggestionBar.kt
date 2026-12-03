package dev.tecla.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/**
 * Top bar, as in Fleksy: a "•••" button on the left (opens the settings) and up to three
 * suggestions shown as pills. The current choice is in bold.
 */
@SuppressLint("ViewConstructor")
class SuggestionBar(context: Context, private var theme: KeyboardTheme) : View(context) {

    interface Listener {
        fun onSuggestionPicked(index: Int)
        fun onMenu()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private var labels: List<String> = emptyList()
    private var current = -1
    private var start = 0
    private var message: String? = null

    private val menuWidth: Float get() = 52f * density
    private val gap: Float get() = 6f * density
    private val slotWidth: Float get() = (width - menuWidth - gap) / SLOTS

    fun setTheme(theme: KeyboardTheme) { this.theme = theme; invalidate() }

    /** Shows [labels] with [current] highlighted, scrolling so the current one is visible. */
    fun show(labels: List<String>, current: Int) {
        this.labels = labels
        this.current = current
        this.message = null
        start = (current - 1).coerceAtMost(labels.size - SLOTS).coerceAtLeast(0)
        invalidate()
    }

    fun showMessage(text: String) {
        message = text
        labels = emptyList()
        invalidate()
    }

    fun clear() {
        labels = emptyList()
        message = null
        current = -1
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (HEIGHT_DP * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(theme.background)
        val cy = height / 2f

        // "•••"
        fillPaint.color = theme.text
        val r = 3.2f * density
        val mx = menuWidth / 2f + 2f * density
        for (i in -1..1) canvas.drawCircle(mx + i * r * 3.1f, cy, r, fillPaint)

        message?.let {
            drawText(canvas, it, menuWidth + (width - menuWidth) / 2f, cy, width - menuWidth - 2 * gap, theme.secondaryText, false)
            return
        }

        val pillH = height * 0.68f
        for (slot in 0 until SLOTS) {
            val index = start + slot
            if (index >= labels.size) break
            val left = menuWidth + slot * slotWidth
            rect.set(left, cy - pillH / 2f, left + slotWidth - gap, cy + pillH / 2f)
            fillPaint.color = theme.pill
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, fillPaint)
            drawText(canvas, labels[index], rect.centerX(), cy, rect.width() - 16f * density, theme.text, index == current)
        }
    }

    private fun drawText(canvas: Canvas, text: String, cx: Float, cy: Float, maxWidth: Float, color: Int, bold: Boolean) {
        textPaint.color = color
        textPaint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textPaint.textSize = 19f * density
        val w = textPaint.measureText(text)
        if (w > maxWidth) textPaint.textSize *= maxWidth / w // shrink long words so they fit
        val fm = textPaint.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            if (event.x < menuWidth) {
                listener?.onMenu()
            } else if (message == null) {
                val slot = ((event.x - menuWidth) / slotWidth).toInt().coerceIn(0, SLOTS - 1)
                val index = start + slot
                if (index < labels.size) listener?.onSuggestionPicked(index)
            }
        }
        return true
    }

    companion object {
        private const val SLOTS = 3
        private const val HEIGHT_DP = 46
    }
}
