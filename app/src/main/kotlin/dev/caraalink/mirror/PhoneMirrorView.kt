package dev.caraalink.mirror

import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.util.TypedValue
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Shows a live mirror of the phone's main display inside the right panel of
 * the AA split screen.
 *
 * Uses [MediaProjection] → [VirtualDisplay] → [TextureView]. The VirtualDisplay
 * is created when the TextureView surface becomes available and resized
 * automatically whenever the panel is resized (e.g. by the split divider).
 *
 * Call [release] when the panel is dismissed so the VirtualDisplay and
 * MediaProjection are properly cleaned up.
 */
class PhoneMirrorView(
    context: Context,
    private val projection: MediaProjection,
) : FrameLayout(context) {

    private var virtualDisplay: VirtualDisplay? = null
    private val texture = TextureView(context)

    /** Shown until the first mirrored frame arrives. */
    private val hint = TextView(context).apply {
        text = "Open any app on your phone\nto mirror it here"
        textSize = 16f
        setTextColor(Color.parseColor("#8AA3A8"))
        gravity = Gravity.CENTER
    }

    init {
        setBackgroundColor(Color.parseColor("#0A0E12"))
        addView(hint, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(texture, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                st.setDefaultBufferSize(w, h)
                createVirtualDisplay(Surface(st), w, h)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                virtualDisplay?.resize(w, h, dpi(w, h))
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                virtualDisplay?.release()
                virtualDisplay = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                if (hint.visibility != GONE) hint.visibility = GONE
            }
        }
    }

    private fun createVirtualDisplay(surface: Surface, w: Int, h: Int) {
        virtualDisplay = projection.createVirtualDisplay(
            "PhoneMirror",
            w, h, dpi(w, h),
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface, null, null,
        )
    }

    fun release() {
        virtualDisplay?.release()
        virtualDisplay = null
    }

    private fun dpi(w: Int, h: Int) =
        (minOf(w, h) / 720f * 213).toInt().coerceIn(120, 320)
}
