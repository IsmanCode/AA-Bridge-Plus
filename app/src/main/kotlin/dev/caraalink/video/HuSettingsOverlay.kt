package dev.caraalink.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.caraalink.R
import dev.caraalink.settings.AppSettings

/**
 * Semi-transparent settings overlay shown directly on the HU display.
 * Slides in as a right-side panel over the current presentation content.
 * Tapping the dark scrim (or ✕) dismisses it.
 *
 * Settings are written to AppSettings immediately on selection.
 *   [onSplitChanged] — split on/off was toggled; caller should call showAa() again.
 *   [onVideoSettingChanged] — fill mode or frame rate changed; caller should call
 *     showAa() again (or trigger an AA reconnect for frame rate).
 *
 * When called from [CarStatusPresentation] (no active AA session), pass empty
 * lambdas — settings persist and apply the next time an AA session starts.
 */
@SuppressLint("ViewConstructor")
class HuSettingsOverlay(
    context: Context,
    private val onDismiss: () -> Unit,
    private val onSplitChanged: () -> Unit = {},
    private val onVideoSettingChanged: () -> Unit = {},
) : FrameLayout(context) {

    init {
        // Transparent click-catcher: tapping outside the panel dismisses the overlay
        // without darkening the AA video behind it.
        addView(View(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { onDismiss() }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(buildPanel(), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.END))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildPanel(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        minimumWidth = dp(300)
        setPadding(dp(24), dp(20), dp(24), dp(32))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#0F1B22"))
            cornerRadii = floatArrayOf(dp(16f), dp(16f), 0f, 0f, 0f, 0f, dp(16f), dp(16f))
        }
        // Consume touches so they don't fall through to the scrim
        setOnTouchListener { _, _ -> true }

        addView(headerRow())
        addView(dividerLine())
        addView(splitSection())
        addView(rightPanelSection())
        addView(panelOrderSection())
        addView(fillModeSection())
        addView(frameRateSection())
    }

    // ── Header ────────────────────────────────────────────────────────────────

    private fun headerRow(): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(4) }

        addView(TextView(context).apply {
            text = context.getString(R.string.hu_settings_title)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E8F1F2"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(TextView(context).apply {
            text = "✕"
            textSize = 22f
            setTextColor(Color.parseColor("#8AA3A8"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), 0, dp(8))
            isClickable = true
            setOnClickListener { onDismiss() }
        })
    }

    // ── Split Screen ──────────────────────────────────────────────────────────

    private fun splitSection(): View = sectionGroup(context.getString(R.string.hu_split_screen)) {
        val enabled = AppSettings.splitScreenEnabled(context)
        toggleRow(listOf(context.getString(R.string.hu_opt_off), context.getString(R.string.hu_opt_on)), selected = if (enabled) 1 else 0) { idx ->
            AppSettings.setSplitScreenEnabled(context, idx == 1)
            onSplitChanged()
        }
    }

    // ── Right Panel ───────────────────────────────────────────────────────────

    private fun rightPanelSection(): View = sectionGroup(context.getString(R.string.hu_right_panel)) {
        val panelOn = AppSettings.appPanelEnabled(context)
        toggleRow(listOf(context.getString(R.string.hu_opt_none), context.getString(R.string.hu_opt_app_panel)), selected = if (panelOn) 1 else 0) { idx ->
            AppSettings.setAppPanelEnabled(context, idx == 1)
            onSplitChanged()
        }
    }

    // ── Panel Order ───────────────────────────────────────────────────────────

    private fun panelOrderSection(): View = sectionGroup(context.getString(R.string.hu_panel_order)) {
        val swapped = AppSettings.splitSwapped(context)
        toggleRow(listOf(context.getString(R.string.hu_opt_aa_app), context.getString(R.string.hu_opt_app_aa)), selected = if (swapped) 1 else 0) { idx ->
            AppSettings.setSplitSwapped(context, idx == 1)
            onSplitChanged()
        }
    }

    // ── Fill Mode ─────────────────────────────────────────────────────────────

    private fun fillModeSection(): View = sectionGroup(context.getString(R.string.hu_fill_mode)) {
        val fill = AppSettings.aaFillMode(context) == AppSettings.AaFillMode.FILL
        toggleRow(listOf(context.getString(R.string.hu_opt_fit), context.getString(R.string.hu_opt_fill)), selected = if (fill) 1 else 0) { idx ->
            AppSettings.setAaFillMode(context, if (idx == 1) AppSettings.AaFillMode.FILL else AppSettings.AaFillMode.FIT)
            onVideoSettingChanged()
        }
    }

    // ── Frame Rate ────────────────────────────────────────────────────────────

    private fun frameRateSection(): View = sectionGroup(context.getString(R.string.hu_frame_rate)) {
        val fps = AppSettings.frameRate(context)
        toggleRow(listOf("30 fps", "60 fps"), selected = if (fps >= 60) 1 else 0) { idx ->
            AppSettings.setFrameRate(context, if (idx == 1) 60 else 30)
            onVideoSettingChanged()
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun sectionGroup(label: String, content: () -> View): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(sectionLabel(label))
        addView(content())
    }

    private fun sectionLabel(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#5EEAD4"))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(20); bottomMargin = dp(8) }
    }

    private fun toggleRow(
        options: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit,
    ): View {
        val buttons = mutableListOf<TextView>()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        options.forEachIndexed { idx, label ->
            val btn = TextView(context).apply {
                text = label
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(12), dp(16), dp(12))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                }
            }
            applyButtonStyle(btn, idx == selected)
            buttons.add(btn)
            row.addView(btn)
        }
        buttons.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                buttons.forEachIndexed { i, b -> applyButtonStyle(b, i == idx) }
                onSelect(idx)
            }
        }
        return row
    }

    private fun applyButtonStyle(btn: TextView, selected: Boolean) {
        btn.setTextColor(if (selected) Color.parseColor("#0A0E12") else Color.parseColor("#8AA3A8"))
        btn.background = GradientDrawable().apply {
            cornerRadius = dp(8f)
            setColor(if (selected) Color.parseColor("#5EEAD4") else Color.parseColor("#1C2B34"))
        }
    }

    private fun dividerLine(): View = View(context).apply {
        setBackgroundColor(Color.parseColor("#1C2B34"))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = dp(8); bottomMargin = dp(4)
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics,
    ).toInt()

    private fun dp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics,
    )
}
