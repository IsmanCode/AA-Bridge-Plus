package dev.caraalink.video

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import dev.caraalink.diagnostics.DiagnosticLogger
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager

/**
 * Owns what the car sees. One private virtual display (never seen by DeX)
 * renders into the encoder's surface and shows Android Auto or a status screen.
 * All work happens on the main thread.
 */
class CarDisplay(
    private val context: Context,
    private val onOpenAa: () -> Unit,
) {
    enum class Mode { STATUS, AA }

    private val main = Handler(Looper.getMainLooper())
    private val logger = DiagnosticLogger(context, "car-display")
    private var carDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    @Volatile var mode = Mode.STATUS
        private set
    /** Last status screen shown; stays put while Android Auto is on screen. */
    @Volatile var screen = CarScreen.STARTING
        private set
    private var touchDownAt = 0L

    /**
     * Point the car display at a (new) encoder surface of [w]x[h].
     *
     * [nativeW] and [nativeH] are the car's actual screen resolution — used
     * only for DPI calculation. When the encoder is running at a capped
     * resolution (e.g. 832×312 for a 1920×720 XL7), the car's hardware scaler
     * upscales the frames back to the native size, so DPI must be calibrated
     * for the native display, not the encode buffer.  Defaults to [w]×[h]
     * when no cap is in effect.
     */
    fun attach(surface: Surface, w: Int, h: Int, nativeW: Int = w, nativeH: Int = h) = main.post {
        val dpi = (minOf(nativeW, nativeH) / 720f * 213).toInt().coerceIn(120, 320)
        val existing = carDisplay
        if (existing == null) {
            val dm = context.getSystemService(DisplayManager::class.java)
            carDisplay = dm.createVirtualDisplay("CarAALink", w, h, dpi, surface, 0)
            if (carDisplay == null) logger.log("createVirtualDisplay returned null -- the car gets no picture")
        } else {
            existing.resize(w, h, dpi)
            existing.surface = surface
        }
        showCurrent()
    }

    fun showStatus(screen: CarScreen) = main.post {
        this.screen = screen
        mode = Mode.STATUS
        showCurrent()
    }

    /**
     * Shows a live Android Auto session at [videoWidth]x[videoHeight] (the
     * resolution actually negotiated with the phone -- see
     * AaServiceDiscovery.configFromSettings()). [onSurface]/[onTouch] wire
     * the decoder and touch forwarding; the caller (CarSession) owns the
     * actual AaSessionProbe/AaVideoDecoder/AaAudioPlayer.
     *
     * [splitRatio] > 0 enables split-screen mode: the AA video occupies that
     * fraction of the screen width, with a draggable divider next to it.
     * [onSplitRatioChanged] is called when the user drags the divider so the
     * caller can persist the new ratio. [onRightPanel] lets the caller inject
     * content into the right panel (phone mirror, widget, etc.).
     */
    fun showAa(
        videoWidth: Int,
        videoHeight: Int,
        widthMargin: Int = 0,
        heightMargin: Int = 0,
        onSurface: (Surface?) -> Unit,
        onTouch: (pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) -> Unit,
        splitRatio: Float = 0f,
        onSplitRatioChanged: ((Float) -> Unit)? = null,
        onRightPanel: ((android.widget.FrameLayout) -> Unit)? = null,
        onCollapse: ((rightPanelTakingOver: Boolean) -> Unit)? = null,
        onSettingsNeedReload: (() -> Unit)? = null,
    ) = main.post {
        aaVideoSize = videoWidth to videoHeight
        aaMargin = widthMargin to heightMargin
        aaOnSurface = onSurface
        aaOnTouch = onTouch
        aaSplitRatio = splitRatio
        aaOnSplitRatioChanged = onSplitRatioChanged
        aaOnRightPanel = onRightPanel
        aaOnCollapse = onCollapse
        aaOnSettingsNeedReload = onSettingsNeedReload
        mode = Mode.AA
        showCurrent()
    }

    private var aaVideoSize: Pair<Int, Int>? = null
    private var aaMargin: Pair<Int, Int> = 0 to 0
    private var aaOnSurface: ((Surface?) -> Unit)? = null
    private var aaOnTouch: ((pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) -> Unit)? = null
    private var aaSplitRatio: Float = 0f
    private var aaOnSplitRatioChanged: ((Float) -> Unit)? = null
    private var aaOnRightPanel: ((android.widget.FrameLayout) -> Unit)? = null
    private var aaOnCollapse: ((Boolean) -> Unit)? = null
    private var aaOnSettingsNeedReload: (() -> Unit)? = null

    private fun showCurrent() {
        val display = carDisplay?.display ?: return
        presentation?.dismiss()
        presentation = try {
            when {
                mode == Mode.AA && aaVideoSize != null -> aaPresentation(display)
                else -> {
                    mode = Mode.STATUS
                    CarStatusPresentation(context, display, screen, onOpenAa)
                }
            }.also { it.show() }
        } catch (e: WindowManager.InvalidDisplayException) {
            logger.log("presentation failed: $e")
            null
        }
    }

    private fun aaPresentation(display: Display): Presentation {
        val (w, h) = aaVideoSize!!
        val (wm, hm) = aaMargin
        return AaCarPresentation(
            context, display, w, h, wm, hm,
            onSurface = { s -> aaOnSurface?.invoke(s) },
            onTouch = { pointers, actionIndex, action -> aaOnTouch?.invoke(pointers, actionIndex, action) },
            splitRatio = aaSplitRatio,
            onSplitRatioChanged = aaOnSplitRatioChanged,
            onRightPanel = aaOnRightPanel,
            onCollapse = aaOnCollapse,
            onSettingsNeedReload = aaOnSettingsNeedReload,
        )
    }

    /** Car touch in car-display pixels, delivered to whatever is on screen. */
    fun touch(action: Int, x: Float, y: Float) = main.post {
        val view = presentation?.window?.decorView ?: return@post
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) touchDownAt = now
        val ev = MotionEvent.obtain(touchDownAt, now, action, x, y, 0)
        view.dispatchTouchEvent(ev)
        ev.recycle()
    }

    /** Draws the current screen again, so a still picture still gives the encoder a fresh frame. */
    fun redraw() = main.post { presentation?.window?.decorView?.invalidate() }

    fun release() = main.post {
        presentation?.dismiss()
        presentation = null
        carDisplay?.release()
        carDisplay = null
    }
}
