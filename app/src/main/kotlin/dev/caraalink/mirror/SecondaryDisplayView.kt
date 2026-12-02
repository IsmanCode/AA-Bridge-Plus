package dev.caraalink.mirror

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.TypedValue
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * Right-panel independent display.
 *
 * Creates a secondary [VirtualDisplay] with [DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION]
 * — an independent screen owned by this app, not a mirror of the phone's main display.
 * Its rendered output is shown in a [TextureView] inside the car's split-screen right panel.
 *
 * By default, [RightPanelPresentation] is shown on the secondary display — a shortcut-grid
 * panel the user can operate from the HU touchscreen.
 *
 * Touch forwarding: touches received by the right panel (from the HU) are dispatched
 * directly to [RightPanelPresentation]'s window decorView. For native apps launched via
 * [launchApp], the user interacts through the phone screen (input routing to non-owned
 * windows requires system permission).
 */
class SecondaryDisplayView(context: Context) : FrameLayout(context) {

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: RightPanelPresentation? = null
    private var displaySurface: Surface? = null   // kept for explicit release
    private val texture = TextureView(context)

    init {
        setBackgroundColor(android.graphics.Color.parseColor("#0A0E12"))
        addView(texture, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                st.setDefaultBufferSize(w, h)
                // Defer out of the draw pass — calling createVirtualDisplay / show()
                // during TextureView.draw() / getTextureLayer() causes
                // InvalidDisplayException. Guard against the surface being destroyed
                // before the runnable fires (rapid attach/detach).
                post { if (texture.isAvailable) createDisplay(Surface(st), w, h) }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                virtualDisplay?.resize(w, h, dpi(w, h))
                presentation?.window?.setLayout(w, h)
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                releaseDisplay()
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }

        texture.setOnTouchListener { _, event ->
            forwardTouch(event)
            true
        }
    }

    private fun createDisplay(surface: Surface, w: Int, h: Int) {
        // Guard against double-create if onSurfaceTextureAvailable fires twice
        // (can happen on some API levels after view detach/re-attach).
        if (virtualDisplay != null) {
            surface.release()
            return
        }

        val dm = context.getSystemService(DisplayManager::class.java)
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

        // The client-side DisplayManager cache is updated via onDisplayAdded, dispatched
        // on the main thread *after* createVirtualDisplay returns. Calling show()
        // synchronously would still race — wait for onDisplayAdded instead.
        var listener: DisplayManager.DisplayListener? = null
        listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                // If virtualDisplay was released before this fires, unregister and bail.
                val vd = virtualDisplay ?: run { dm.unregisterDisplayListener(this); return }
                if (displayId != vd.display?.displayId) return
                dm.unregisterDisplayListener(this)
                val display = vd.display ?: return
                try {
                    presentation = RightPanelPresentation(context, display, ::launchApp)
                        .also { it.show() }
                } catch (e: WindowManager.InvalidDisplayException) {
                    android.util.Log.w("SecondaryDisplay", "show failed: $e")
                    releaseDisplay()
                }
            }
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {}
        }
        dm.registerDisplayListener(listener, mainHandler)

        displaySurface = surface
        virtualDisplay = try {
            dm.createVirtualDisplay(
                "SecondaryPanel",
                w, h, dpi(w, h),
                surface,
                // FLAG_PRESENTATION: independent app-owned display, no special permission
                // needed. FLAG_PUBLIC requires CAPTURE_VIDEO_OUTPUT (signature-level) and
                // silently returns null on most devices without it.
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
            )
        } catch (e: Exception) {
            android.util.Log.e("SecondaryDisplay", "createVirtualDisplay failed: $e")
            null
        }

        if (virtualDisplay == null) {
            dm.unregisterDisplayListener(listener)
            displaySurface?.release()
            displaySurface = null
        }
    }

    private fun releaseDisplay() {
        presentation?.dismiss()
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
        displaySurface?.release()
        displaySurface = null
    }

    // Last-resort cleanup if the view is removed without an explicit release() call.
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        releaseDisplay()
    }

    /**
     * Forwards a touch event from the right panel (car display coordinates) to the
     * secondary display's Presentation window. Scales coordinates so the mapped
     * point matches the Presentation's layout even if the TextureView was scaled.
     */
    private fun forwardTouch(event: MotionEvent) {
        val decorView = presentation?.window?.decorView ?: return
        val tw = texture.width.toFloat().coerceAtLeast(1f)
        val th = texture.height.toFloat().coerceAtLeast(1f)
        val dw = (virtualDisplay?.display?.width ?: tw.toInt()).toFloat()
        val dh = (virtualDisplay?.display?.height ?: th.toInt()).toFloat()
        val scaleX = dw / tw
        val scaleY = dh / th

        val pointerCount = event.pointerCount
        val props = Array(pointerCount) { MotionEvent.PointerProperties() }
        val coords = Array(pointerCount) { MotionEvent.PointerCoords() }
        for (i in 0 until pointerCount) {
            event.getPointerProperties(i, props[i])
            event.getPointerCoords(i, coords[i])
            coords[i].x *= scaleX
            coords[i].y *= scaleY
        }
        // Strip FLAG_WINDOW_IS_OBSCURED / FLAG_WINDOW_IS_PARTIALLY_OBSCURED: these flags
        // reflect the TextureView's window state, not the Presentation's. Forwarding them
        // causes FilterTouchesWhenObscured to silently swallow taps on API 29+.
        val safeFlags = event.flags and
            (MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED).inv()
        val scaled = MotionEvent.obtain(
            event.downTime, event.eventTime, event.action,
            pointerCount, props, coords,
            event.metaState, event.buttonState,
            event.xPrecision * scaleX, event.yPrecision * scaleY,
            event.deviceId, event.edgeFlags, event.source, safeFlags,
        )
        decorView.dispatchTouchEvent(scaled)
        scaled.recycle()
    }

    /**
     * Launches [intent] on the phone's main display.
     *
     * VIRTUAL_DISPLAY_FLAG_PRESENTATION displays are app-private: third-party
     * apps can't reliably run on them (some throw SecurityException, some
     * silently ignore the launch). The right panel is a quick-launch grid —
     * tapping a tile opens the app on the phone screen, the shortcut grid
     * stays visible in the panel.
     */
    fun launchApp(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            android.util.Log.e("SecondaryDisplay", "launchApp failed: $e")
        }
    }

    fun release() = releaseDisplay()

    private fun dpi(w: Int, h: Int) =
        (minOf(w, h) / 720f * 213).toInt().coerceIn(120, 320)

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics,
    ).toInt()
}
