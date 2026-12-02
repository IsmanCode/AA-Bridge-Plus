package dev.caraalink.video

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.caraalink.settings.AppSettings

/**
 * On-phone visual simulation of the split-screen layout — no car or Android
 * Auto session needed.
 *
 * Shows the [SplitLayout] with two mock panels:
 *   Left  — dark navy, labelled "Android Auto", updates its size text live
 *   Right — slightly lighter, labelled "Second Panel", updates its size text live
 *
 * Drag the teal divider bar to verify:
 *   • Both panels resize immediately (responsive layout)
 *   • The ratio readout at the top updates in real time
 *   • The persisted ratio is saved on drag-end (shown with a toast)
 *
 * Accessible from Developer Tools → "Split Screen Preview".
 */
class SplitPreviewActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val savedRatio = AppSettings.splitScreenRatio(this)
        val dividerPx = dp(10)

        // ── ratio readout (top overlay) ───────────────────────────────────
        val ratioLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#5EEAD4"))
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
            setBackgroundColor(Color.parseColor("#80000000")) // semi-transparent
        }

        fun updateRatioLabel(ratio: Float) {
            val pct = (ratio * 100).toInt()
            ratioLabel.text = "AA $pct%  |  Second ${100 - pct}%  (drag the teal bar)"
        }
        updateRatioLabel(savedRatio)

        // ── left panel (AA mock) ──────────────────────────────────────────
        val leftSizeLabel = sizeLabel("AA panel")
        val leftPanel = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0A0E12"))
            addView(leftSizeLabel, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ))
            addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                val w = r - l; val h = b - t
                if (w > 0 && h > 0) leftSizeLabel.text = "Android Auto\n${w} × ${h} px"
            }
        }

        // ── right panel (second panel mock) ──────────────────────────────
        val rightSizeLabel = sizeLabel("Second panel")
        val rightPanel = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121A20"))
            addView(rightSizeLabel, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ))
            addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                val w = r - l; val h = b - t
                if (w > 0 && h > 0) rightSizeLabel.text = "Second Panel\n${w} × ${h} px"
            }
        }

        // ── split layout ──────────────────────────────────────────────────
        val split = SplitLayout(
            context = this,
            splitRatio = savedRatio,
            dividerWidthPx = dividerPx,
            onRatioChanged = { newRatio ->
                AppSettings.setSplitScreenRatio(this, newRatio)
                updateRatioLabel(newRatio)
                android.widget.Toast.makeText(
                    this,
                    "Saved split ratio: ${(newRatio * 100).toInt()}% / ${(100 - newRatio * 100).toInt()}%",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            },
            onCollapse = {
                android.widget.Toast.makeText(
                    this,
                    "Collapsed — split screen disabled",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
                AppSettings.setSplitScreenEnabled(this, false)
                finish()
            },
        )

        // Override ratio label live during drag (SplitLayout updates splitRatio directly)
        // by hooking the layout pass on the split itself.
        split.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateRatioLabel(split.splitRatio)
        }

        split.addView(leftPanel,  ViewGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        split.addView(rightPanel, ViewGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))

        // ── root: ratio readout on top of the split ───────────────────────
        val root = FrameLayout(this)
        root.addView(split, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        root.addView(ratioLabel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ))
        root.addView(gearButton(root), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END,
        ).apply { val m = dp(14); setMargins(m, m, m, m) })

        setContentView(root)
    }

    private fun gearButton(root: android.widget.FrameLayout): android.view.View = TextView(this).apply {
        text = "⚙"
        textSize = 20f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#5EEAD4"))
        gravity = Gravity.CENTER
        val pad = dp(10)
        setPadding(pad, pad, pad, pad)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.argb(180, 10, 14, 18))
            cornerRadius = dp(40).toFloat()
        }
        isClickable = true
        setOnClickListener {
            var overlay: HuSettingsOverlay? = null
            overlay = HuSettingsOverlay(
                context = this@SplitPreviewActivity,
                onDismiss = { root.removeView(overlay) },
                onSplitChanged = {
                    android.widget.Toast.makeText(
                        this@SplitPreviewActivity,
                        "Split: ${if (AppSettings.splitScreenEnabled(this@SplitPreviewActivity)) "On" else "Off"}",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
                onVideoSettingChanged = {
                    android.widget.Toast.makeText(
                        this@SplitPreviewActivity,
                        "Video setting changed (applies on next AA session)",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
            )
            root.addView(overlay, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            ))
        }
    }

    private fun sizeLabel(initial: String) = TextView(this).apply {
        text = initial
        textSize = 18f
        setTextColor(Color.parseColor("#8AA3A8"))
        typeface = Typeface.MONOSPACE
        gravity = Gravity.CENTER
        setPadding(dp(16), 0, dp(16), 0)
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics,
    ).toInt()
}
