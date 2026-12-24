package com.mekinial.karte

import com.mekinial.karte.core.RoadStopAhead
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.mekinial.karte.core.SpeedSign
import kotlin.math.max

/**
 * The speed limit where you are, as the road sign it is, with your own speed beside it (red when you're
 * over). In the corner of the convoy map, on the phone and the car screen alike; hidden when the limit
 * isn't known. On a car screen ([showsStop]) the next petrol station and rest stop stand above it: the
 * phone has those in its panel. Drawn rather than laid out, so both screens show the same thing.
 */
@SuppressLint("ViewConstructor")
internal class SpeedSignView(context: Context, private val size: Float = 1f, private val showsStop: Boolean = false) : View(context) {
    private var sign: SpeedSign? = null
    private var stops: List<RoadStopAhead> = emptyList()
    private val dp = context.resources.displayMetrics.density * size
    private val disc = 56 * dp
    private val pillHeight = 44 * dp
    private val pillWidth = 74 * dp // room for three figures, so it never changes width
    private val chipHeight = 32 * dp
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000 }
    private val figures = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15 * dp; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val box = RectF()

    init {
        visibility = GONE
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START)
    }

    fun show(sign: SpeedSign?, next: List<RoadStopAhead>) {
        val stops = if (showsStop) next else emptyList()
        if (sign == this.sign && chipText(stops) == chipText(this.stops)) return
        val sameSize = chipText(stops) == chipText(this.stops) && (sign == null) == (this.sign == null)
        this.sign = sign
        this.stops = stops
        contentDescription = sign?.spoken
        visibility = if (sign == null && stops.isEmpty()) GONE else VISIBLE
        if (!sameSize) requestLayout()
        invalidate()
    }

    /** Keeps it in the bottom left of the part of the map that isn't covered, above the map's credit. */
    fun place(leftPx: Int, bottomPx: Int) {
        val p = layoutParams as FrameLayout.LayoutParams
        val left = leftPx + (12 * dp).toInt()
        val bottom = bottomPx + (36 * context.resources.displayMetrics.density).toInt()
        if (p.leftMargin == left && p.bottomMargin == bottom) return
        p.leftMargin = left
        p.bottomMargin = bottom
        layoutParams = p
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val signWidth = if (sign == null) 0f else disc / 2 + pillWidth + 4 * dp
        val chipWidth = chipWidth()
        val height = (if (sign == null) 0f else disc + 3 * dp) + (if (stops.isEmpty()) 0f else chipHeight + 3 * dp) + if (sign != null && stops.isNotEmpty()) 5 * dp else 0f
        setMeasuredDimension(resolveSize(max(signWidth, chipWidth).toInt() + 2, widthMeasureSpec), resolveSize(height.toInt() + 2, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        if (stops.isNotEmpty()) {
            box.set(0f, 0f, chipWidth(), chipHeight)
            pill(canvas, INK)
            words.color = IVORY
            var x = EDGE * dp
            for (s in stops) {
                s.stop.kind.icon.draw(context, canvas, x + ICON * dp / 2, chipHeight / 2, ICON * dp, IVORY)
                x += (ICON + BESIDE) * dp
                canvas.drawText(s.text, x, chipHeight / 2 - (words.ascent() + words.descent()) / 2, words)
                x += words.measureText(s.text) + BETWEEN * dp
            }
        }
        val s = sign ?: return
        val top = height - disc - 3 * dp
        val middle = top + disc / 2
        // Your speed, tucked behind the sign.
        box.set(disc / 2, middle - pillHeight / 2, disc / 2 + pillWidth, middle + pillHeight / 2)
        pill(canvas, if (s.isOver) OVER else INK)
        val centre = disc + (box.right - disc) / 2 - 1 * dp
        figures.color = 0xFFFFFFFF.toInt()
        figures.textSize = 21 * dp
        canvas.drawText(s.speedKmh.toString(), centre, middle + 3 * dp, figures)
        figures.textSize = 10.5f * dp
        figures.color = 0xE6FFFFFF.toInt()
        canvas.drawText("km/h", centre, middle + 15 * dp, figures)
        // The sign.
        canvas.drawCircle(disc / 2, middle + 1.5f * dp, disc / 2, shadow)
        fill.color = RING
        canvas.drawCircle(disc / 2, middle, disc / 2, fill)
        fill.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(disc / 2, middle, disc / 2 - 6 * dp, fill)
        figures.color = 0xFF111417.toInt()
        figures.textSize = (if (s.limitKmh >= 100) 19 else 23) * dp
        canvas.drawText(s.limitKmh.toString(), disc / 2, middle - (figures.ascent() + figures.descent()) / 2, figures)
    }

    /** What the chip says, to tell whether it changed. */
    private fun chipText(stops: List<RoadStopAhead>) = stops.map { it.words }

    /** An icon and its words for each stop, with room between them. */
    private fun chipWidth(): Float =
        if (stops.isEmpty()) 0f
        else 2 * EDGE * dp + stops.sumOf { ((ICON + BESIDE) * dp + words.measureText(it.text)).toDouble() }.toFloat() + (stops.size - 1) * BETWEEN * dp

    private fun pill(canvas: Canvas, color: Int) {
        val r = box.height() / 2
        box.offset(0f, 1.5f * dp)
        canvas.drawRoundRect(box, r, r, shadow)
        box.offset(0f, -1.5f * dp)
        fill.color = color
        canvas.drawRoundRect(box, r, r, fill)
    }

    private companion object {
        const val INK = 0xFF121B17.toInt()
        const val IVORY = 0xFFF0F1EA.toInt()
        const val EDGE = 12f
        const val ICON = 18f
        const val BESIDE = 6f
        const val BETWEEN = 14f
        const val OVER = 0xFFC62828.toInt()
        const val RING = 0xFFD32F2F.toInt()
    }
}
