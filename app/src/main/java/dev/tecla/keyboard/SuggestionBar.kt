package dev.tecla.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/** Row of up to three suggestions above the keys. The current choice is highlighted. */
@SuppressLint("ViewConstructor")
class SuggestionBar(context: Context, private var theme: KeyboardTheme) : View(context) {

    fun interface Listener {
        fun onSuggestionPicked(index: Int)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var labels: List<String> = emptyList()
    private var current = -1
    private var start = 0
    private var message: String? = null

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
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f

        message?.let {
            textPaint.color = theme.secondaryText
            textPaint.typeface = Typeface.DEFAULT
            textPaint.textSize = 15f * density
            canvas.drawText(it, width / 2f, baseline, textPaint)
            return
        }

        val slotW = width / SLOTS.toFloat()
        linePaint.color = theme.specialKey
        for (slot in 0 until SLOTS) {
            val index = start + slot
            if (index >= labels.size) break
            val selected = index == current
            textPaint.color = if (selected) theme.accent else theme.text
            textPaint.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textPaint.textSize = 17f * density
            // Shrink long words so they fit in the slot.
            val maxW = slotW - 12f * density
            val w = textPaint.measureText(labels[index])
            if (w > maxW) textPaint.textSize *= maxW / w
            val fmi = textPaint.fontMetrics
            canvas.drawText(labels[index], slotW * slot + slotW / 2f, cy - (fmi.ascent + fmi.descent) / 2f, textPaint)
            if (slot > 0) canvas.drawRect(slotW * slot - density / 2, height * 0.25f, slotW * slot + density / 2, height * 0.75f, linePaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP && message == null) {
            val slot = (event.x / (width / SLOTS.toFloat())).toInt().coerceIn(0, SLOTS - 1)
            val index = start + slot
            if (index < labels.size) listener?.onSuggestionPicked(index)
        }
        return true
    }

    companion object {
        private const val SLOTS = 3
        private const val HEIGHT_DP = 42
    }
}
