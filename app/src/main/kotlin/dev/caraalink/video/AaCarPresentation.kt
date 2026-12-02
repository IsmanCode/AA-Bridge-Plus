package dev.caraalink.video

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Car-side view for a live Android Auto session: the decoded video,
 * letterboxed to its real resolution, with touches forwarded live
 * (down/move/up) rather than replayed as a synthesized stroke -- AA expects
 * real-time touch, not a single gesture like phone mirroring does.
 *
 * When [splitRatio] > 0 the layout becomes two side-by-side panels separated
 * by a draggable [SplitLayout] divider. The left panel shows the AA video;
 * the right panel is a black placeholder ready to host a second content view
 * (phone mirror, widget, etc.) wired through [onRightPanel]. Both panels use
 * addOnLayoutChangeListener so their content scales to whatever width the
 * divider currently gives them — no extra wiring needed.
 */
class AaCarPresentation(
    context: Context,
    display: Display,
    private val videoWidth: Int,
    private val videoHeight: Int,
    /**
     * What we told AA to pad the frame with (see AaServiceDiscovery's
     * autoMargin()) -- confirmed from mrmees/open-android-auto's own docs
     * (docs/video-resolution.md, GPL-3.0, facts only): the phone renders
     * its UI into a CENTERED sub-region of the frame and fills the margin
     * itself with black, and the head unit is expected to crop that black
     * out, not just scale the whole (content+black) frame to fit. We were
     * doing the latter -- scaling the full frame shrinks the actual
     * content more than necessary, which is the "could be sized bigger"
     * extra black space reported live. Zero when autoCrop/margins aren't
     * in use (e.g. FILL mode, which sends no margin at all).
     */
    private val widthMargin: Int = 0,
    private val heightMargin: Int = 0,
    private val onSurface: (Surface?) -> Unit,
    private val onTouch: (pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) -> Unit,
    /**
     * 0f  = full-screen AA (original behaviour, no layout change).
     * 0.2–0.8 = split mode: fraction of total screen width given to the AA
     * panel. The right panel is sized to the remainder minus the divider bar.
     */
    private val splitRatio: Float = 0f,
    /** Fired when the user drags the divider; persist the new ratio here. */
    private val onSplitRatioChanged: ((Float) -> Unit)? = null,
    /** Optional: populate the right panel with custom content (phone mirror, etc.). */
    private val onRightPanel: ((FrameLayout) -> Unit)? = null,
    /**
     * Called when the user drags either side below 10%.
     * [rightPanelTakingOver] = true  → right panel expanded to fill → save a
     *   tiny AA ratio and rebuild so the right panel nearly fills the screen.
     * [rightPanelTakingOver] = false → right panel collapsed → disable split.
     */
    private val onCollapse: ((rightPanelTakingOver: Boolean) -> Unit)? = null,
    /**
     * Called when the user changes a display setting (fill mode, frame rate,
     * or the split toggle) from the HU settings overlay — the caller should
     * call showAa() again to pick up the new settings.
     */
    private val onSettingsNeedReload: (() -> Unit)? = null,
) : Presentation(context, display) {

    private var surface: Surface? = null
    private val touchLogger = dev.caraalink.diagnostics.DiagnosticLogger(context, "aa-touch")

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val aaPanel = buildAaPanel()
        val outerRoot = FrameLayout(context)
        if (splitRatio > 0f) {
            val dividerPx = dp(10)
            // When swapped: app panel is left, AA is right. SplitLayout's ratio
            // always means "fraction given to child 0 (left)", so we invert it so
            // the AA panel keeps the same visual width regardless of which side it's on.
            val swapped = dev.caraalink.settings.AppSettings.splitSwapped(context)
            val layoutRatio = if (swapped) 1f - splitRatio else splitRatio
            val split = SplitLayout(
                context, layoutRatio, dividerPx,
                onRatioChanged = { newRatio ->
                    // Convert back to "AA panel fraction" before persisting.
                    val aaRatio = if (swapped) 1f - newRatio else newRatio
                    onSplitRatioChanged?.invoke(aaRatio)
                },
                onCollapse = { collapsingLeft ->
                    // Child 0 = AA when !swapped, right panel when swapped.
                    // "right panel taking over" = left child (AA) collapsed XOR
                    // panels are swapped (then left child is the right panel).
                    onCollapse?.invoke(collapsingLeft xor swapped)
                },
            )
            val rightPanel = FrameLayout(context).apply {
                setBackgroundColor(Color.parseColor("#0A0E12"))
            }
            onRightPanel?.invoke(rightPanel)
            if (swapped) {
                split.addView(rightPanel, ViewGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
                split.addView(aaPanel, ViewGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
            } else {
                split.addView(aaPanel, ViewGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
                split.addView(rightPanel, ViewGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            outerRoot.addView(split, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // Swap button sits centered on the divider and follows it as it's dragged.
            val swapBtn = swapButton()
            outerRoot.addView(swapBtn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val leftChild = split.getChildAt(0)
            fun positionSwap() {
                if (split.width <= 0 || swapBtn.width <= 0 || outerRoot.height <= 0) return
                val divCenterX = leftChild.right + dividerPx / 2f
                swapBtn.translationX = divCenterX - swapBtn.width / 2f
                swapBtn.translationY = outerRoot.height / 2f - swapBtn.height / 2f
            }
            split.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionSwap() }
            outerRoot.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionSwap() }
            outerRoot.post { positionSwap() }
        } else {
            outerRoot.addView(aaPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(outerRoot)
    }

    private fun swapButton(): View = TextView(context).apply {
        text = "⇄"
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#5EEAD4"))
        gravity = Gravity.CENTER
        val pad = dp(10)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            setColor(Color.argb(180, 10, 14, 18))
            cornerRadius = dp(40).toFloat()
        }
        isClickable = true
        setOnClickListener {
            val swapped = dev.caraalink.settings.AppSettings.splitSwapped(context)
            dev.caraalink.settings.AppSettings.setSplitSwapped(context, !swapped)
            onSettingsNeedReload?.invoke()
        }
    }

    /**
     * Builds the AA video panel: a black FrameLayout containing the TextureView
     * (sized by an OnLayoutChangeListener so it always fills its container) and
     * the "Starting…" overlay. Extracted so the same panel works in both
     * full-screen and split-screen layouts.
     *
     * Responsiveness: whenever this panel is resized — including when the split
     * divider moves — the layout change listener recalculates the TextureView
     * dimensions so the AA video fills the new panel size automatically.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun buildAaPanel(): FrameLayout {
        val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        val area = FrameLayout(context)
        val texture = TextureView(context)
        // The handshake can take a while; say so until the first frame lands instead of showing black.
        val starting = TextView(context).apply {
            setText(dev.caraalink.R.string.car_starting)
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                st.setDefaultBufferSize(videoWidth, videoHeight)
                surface = Surface(st).also(onSurface)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                onSurface(null)
                surface?.release()
                surface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                if (starting.visibility != View.GONE) starting.visibility = View.GONE
            }
        }
        // Multi-touch (pinch/rotate): AA's TouchEvent.touch_location is a
        // repeated field (confirmed from mrmees/open-android-auto's
        // docs/protocol-reference.md, GPL-3.0, field numbers only) -- every
        // currently-down finger goes in one message, with actionIndex saying
        // which one triggered this particular down/up/move.
        var lastMoveAt = 0L
        texture.setOnTouchListener { v, ev ->
            val action = when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 1
                MotionEvent.ACTION_MOVE -> {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastMoveAt < 30) return@setOnTouchListener true
                    lastMoveAt = now
                    2
                }
                else -> return@setOnTouchListener true
            }
            // AA expects touch already remapped into the CONTENT region's
            // own coordinate space (0..contentWidth, 0..contentHeight), not
            // the full frame -- confirmed from mrmees/open-android-auto's
            // docs/video-resolution.md (GPL-3.0, facts only): "Touches in
            // the content region map to full AA coordinate space
            // (0-remoteWidth x 0-remoteHeight)", remoteWidth/Height being
            // the content dimensions, margins split evenly. We were sending
            // full-FRAME coordinates (margin baked in) unchanged -- off by
            // exactly half the margin on whichever axis has one, which is
            // exactly the "touch registers lower" symptom (half of a 360px
            // heightMargin = 180px low).
            val contentWidth = (videoWidth - widthMargin).coerceAtLeast(1)
            val contentHeight = (videoHeight - heightMargin).coerceAtLeast(1)
            val pointers = (0 until ev.pointerCount).map { i ->
                val fullX = (ev.getX(i) / v.width * videoWidth).toInt()
                val fullY = (ev.getY(i) / v.height * videoHeight).toInt()
                val x = (fullX - widthMargin / 2).coerceIn(0, contentWidth - 1)
                val y = (fullY - heightMargin / 2).coerceIn(0, contentHeight - 1)
                Triple(x, y, ev.getPointerId(i))
            }
            // Owner reports touch registering lower than where they press,
            // for AA specifically -- the render/crop math checks out on
            // paper (touch and render use the identical scale+offset), so
            // rather than guess again, log the actual numbers: raw view
            // coords, view size, and the resulting video-pixel coords. Next
            // capture, compare the logged (x,y) for a tap on a known AA
            // button against that button's real on-screen position.
            if (action == 0) {
                touchLogger.log("DOWN rawX=${ev.getX(0)} rawY=${ev.getY(0)} viewW=${v.width} viewH=${v.height} " +
                    "videoW=$videoWidth videoH=$videoHeight widthMargin=$widthMargin heightMargin=$heightMargin " +
                    "-> mappedX=${pointers[0].first} mappedY=${pointers[0].second}")
            }
            onTouch(pointers, ev.actionIndex, action)
            true
        }
        area.clipChildren = true
        area.addView(texture, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        // Responsive scaling: fires on every layout pass, including when the split
        // divider moves and resizes this panel. Recalculates the TextureView size
        // so the AA video always fills the available width/height.
        area.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val aw = r - l
            val ah = b - t
            if (aw <= 0 || ah <= 0) return@addOnLayoutChangeListener
            // AA has no resolution matching CarbitLink's 2.67:1 panel (confirmed:
            // the car reports 1920x720, AA only offers 16:9-family sizes), so one
            // of these two tradeoffs is unavoidable. FIT (min) letterboxes/
            // pillarboxes with nothing cropped; FILL (max) covers the whole
            // panel and relies on `area.clipChildren` to cut off the overflow.
            // With a margin in use, the real content region is smaller than
            // the full frame -- scale against THAT so the content (not the
            // content-plus-AA's-own-black-padding) fills the available
            // space; the margin portion then extends past the screen edge
            // and gets clipped by area.clipChildren, cropping the black out
            // exactly as the protocol doc describes.
            val contentWidth = (videoWidth - widthMargin).coerceAtLeast(1)
            val contentHeight = (videoHeight - heightMargin).coerceAtLeast(1)
            val scale = if (dev.caraalink.settings.AppSettings.aaFillMode(context) == dev.caraalink.settings.AppSettings.AaFillMode.FILL) {
                maxOf(aw.toFloat() / contentWidth, ah.toFloat() / contentHeight)
            } else {
                minOf(aw.toFloat() / contentWidth, ah.toFloat() / contentHeight)
            }
            val w = (videoWidth * scale).toInt()
            val h = (videoHeight * scale).toInt()
            val lp = texture.layoutParams as FrameLayout.LayoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                texture.post { texture.layoutParams = lp }
            }
        }
        root.addView(area, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(starting, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dev.caraalink.diagnostics.PerfStats.attachHud(context, root)
        return root
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics,
    ).toInt()
}
