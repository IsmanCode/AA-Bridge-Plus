package dev.caraalink.video

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ViewGroup

/**
 * A two-panel horizontal split layout with a draggable divider.
 *
 * Expects exactly two children added via addView():
 *   index 0 — left panel (Android Auto video)
 *   index 1 — right panel (second content)
 *
 * [splitRatio] is the fraction of total width given to the left panel (0.2–0.8).
 * When the user drags the divider to a new position, [onRatioChanged] fires with
 * the new ratio so the caller can persist it.
 *
 * Both panels receive a fresh measure+layout pass whenever [splitRatio] changes,
 * so any content that uses addOnLayoutChangeListener (e.g. the AA video's
 * TextureView resize logic) automatically responds.
 */
class SplitLayout @JvmOverloads constructor(
    context: Context,
    var splitRatio: Float = 0.6f,
    private val dividerWidthPx: Int = 20,
    private val onRatioChanged: ((Float) -> Unit)? = null,
    /**
     * Called when the user drags either side below [COLLAPSE_THRESHOLD] and
     * lifts their finger. [collapsingLeft] is true when the LEFT child is the
     * one that shrank below the threshold (right child is taking over), false
     * when the right child shrank (left child is taking over).
     */
    private val onCollapse: ((collapsingLeft: Boolean) -> Unit)? = null,
) : ViewGroup(context) {

    private var dragging = false
    private var dragStartX = 0f
    private var dragStartRatio = 0f

    // Accent teal from Theme.kt Dash palette
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5EEAD4")
        style = Paint.Style.FILL
    }

    // Handle dots use the background colour so they "cut through" the bar
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0A0E12")
        style = Paint.Style.FILL
    }

    init {
        setWillNotDraw(false)
    }

    // ── layout ───────────────────────────────────────────────────────────────

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val leftW = leftWidth(w, dividerWidthPx, splitRatio)
        val rightW = w - dividerWidthPx - leftW

        if (childCount >= 1) {
            getChildAt(0).measure(
                MeasureSpec.makeMeasureSpec(leftW.coerceAtLeast(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
        }
        if (childCount >= 2) {
            getChildAt(1).measure(
                MeasureSpec.makeMeasureSpec(rightW.coerceAtLeast(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val lw = leftWidth(w, dividerWidthPx, splitRatio)
        val divR = lw + dividerWidthPx
        getChildAt(0)?.layout(0, 0, lw, h)
        getChildAt(1)?.layout(divR, 0, w, h)
    }

    companion object {
        /** If either side's ratio falls below this during a drag, collapse to single screen on release. */
        const val COLLAPSE_THRESHOLD = 0.1f

        /**
         * Pure layout math — no Android context needed.
         * Returns the pixel width of the left (AA) panel given [totalW] total pixels,
         * [dividerWidthPx] divider bar width, and [splitRatio] (display-clamped 0.1–0.9).
         * Extracted here so unit tests can verify it without Robolectric.
         */
        fun leftWidth(totalW: Int, dividerWidthPx: Int, splitRatio: Float): Int =
            ((totalW - dividerWidthPx) * splitRatio.coerceIn(0.1f, 0.9f)).toInt()

        /** Width of the right panel — always totalW minus divider minus left. */
        fun rightWidth(totalW: Int, dividerWidthPx: Int, splitRatio: Float): Int =
            totalW - dividerWidthPx - leftWidth(totalW, dividerWidthPx, splitRatio)

        /**
         * Simulates one drag step. Given a drag of [deltaPx] pixels on a view of
         * [totalW] width, returns the new unclamped ratio in [0.0, 1.0].
         * Values outside [COLLAPSE_THRESHOLD, 1 - COLLAPSE_THRESHOLD] signal a
         * collapse intent; the caller (onTouchEvent) decides what to do with them.
         */
        fun applyDrag(startRatio: Float, deltaPx: Float, totalW: Int, dividerWidthPx: Int): Float =
            (startRatio + deltaPx / (totalW - dividerWidthPx).toFloat().coerceAtLeast(1f))
                .coerceIn(0f, 1f)

        /** True when [ratio] indicates that one side has shrunk below the collapse threshold. */
        fun isCollapsing(ratio: Float): Boolean =
            ratio < COLLAPSE_THRESHOLD || ratio > 1f - COLLAPSE_THRESHOLD
    }

    // ── drawing ──────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val lw = leftWidth(width, dividerWidthPx, splitRatio)
        val divL = lw.toFloat()
        val divR = divL + dividerWidthPx
        val h = height.toFloat()

        // Divider bar
        canvas.drawRect(divL, 0f, divR, h, dividerPaint)

        // Three dots centred on the bar as a drag hint
        val cx = (divL + divR) / 2f
        val cy = h / 2f
        val dotR = 3f
        for (i in -1..1) {
            canvas.drawCircle(cx, cy + i * 14f, dotR, dotPaint)
        }
    }

    // ── touch / drag ─────────────────────────────────────────────────────────

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        val lw = leftWidth(width, dividerWidthPx, splitRatio)
        // Widen the hit target to ±16 px so a fat finger lands reliably.
        return ev.x >= lw - 16f && ev.x <= lw + dividerWidthPx + 16f
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                dragStartX = ev.x
                dragStartRatio = splitRatio
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                splitRatio = applyDrag(dragStartRatio, ev.x - dragStartX, width, dividerWidthPx)
                requestLayout()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                if (isCollapsing(splitRatio)) {
                    onCollapse?.invoke(splitRatio < COLLAPSE_THRESHOLD)
                } else {
                    onRatioChanged?.invoke(splitRatio)
                }
                return true
            }
        }
        return false
    }
}
