package dev.caraalink.mirror

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import dev.caraalink.R
import dev.caraalink.settings.AppSettings

/**
 * Phone-side settings screen for configuring the right-panel shortcut grid.
 *
 * Shows the current shortcut list with per-item Remove buttons, and an
 * "Add App" button that opens a dialog with all installed launchable apps.
 * Changes are written to [AppSettings] immediately — the HU panel reads
 * the same list next time it is shown.
 */
class RightPanelShortcutsActivity : AppCompatActivity() {

    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.apply {
            title = getString(R.string.shortcuts_title)
            setDisplayHomeAsUpEnabled(true)
        }

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        outer.addView(listContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        outer.addView(addButton(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(16)
        })
        outer.addView(hintText(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(12)
        })

        setContentView(ScrollView(this).apply { addView(outer) })
        rebuildList()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    // ── List ──────────────────────────────────────────────────────────────────

    private fun rebuildList() {
        listContainer.removeAllViews()
        val shortcuts = AppSettings.rightPanelShortcuts(this)
        if (shortcuts.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = getString(R.string.shortcuts_empty)
                textSize = 13f
                setTextColor(Color.parseColor("#5B7A82"))
                setPadding(0, dp(8), 0, dp(8))
            })
            return
        }
        shortcuts.forEachIndexed { index, item ->
            listContainer.addView(shortcutRow(item, index))
            listContainer.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#EEEEEE"))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1)
            })
        }
    }

    private fun shortcutRow(item: AppSettings.ShortcutDef, index: Int): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))

            // Custom shortcuts store the URL in pkg (startsWith "http").
            val isCustomUrl = item.pkg.startsWith("http")
            val installed = isCustomUrl || packageManager.getLaunchIntentForPackage(item.pkg) != null
            // Show the URL endpoint for all shortcuts: custom URLs use pkg directly,
            // WEB_URLS-mapped defaults map package → URL, unknown packages show the pkg name.
            val subtitle = when {
                isCustomUrl -> item.pkg
                AppSettings.WEB_URLS.containsKey(item.pkg) -> AppSettings.WEB_URLS[item.pkg]!!
                installed   -> item.pkg
                else        -> getString(R.string.shortcuts_not_installed, item.pkg)
            }

            addView(LinearLayout(this@RightPanelShortcutsActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                addView(TextView(this@RightPanelShortcutsActivity).apply {
                    text = item.label
                    textSize = 15f
                    setTextColor(if (installed) Color.parseColor("#212121") else Color.parseColor("#AAAAAA"))
                })
                addView(TextView(this@RightPanelShortcutsActivity).apply {
                    text = subtitle
                    textSize = 11f
                    setTextColor(Color.parseColor("#888888"))
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(2)
                    }
                })
            })

            // Edit button
            addView(TextView(this@RightPanelShortcutsActivity).apply {
                text = getString(R.string.shortcuts_action_edit)
                textSize = 12f
                setTextColor(Color.parseColor("#00897B"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E8F5F3"))
                    cornerRadius = dp(8f)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { showEditShortcutDialog(index, item) }
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
            })

            // Remove button
            addView(TextView(this@RightPanelShortcutsActivity).apply {
                text = getString(R.string.shortcuts_action_remove)
                textSize = 12f
                setTextColor(Color.parseColor("#C0392B"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FFF0F0"))
                    cornerRadius = dp(8f)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val list = AppSettings.rightPanelShortcuts(this@RightPanelShortcutsActivity)
                        .toMutableList()
                    if (index < list.size) {
                        list.removeAt(index)
                        AppSettings.setRightPanelShortcuts(this@RightPanelShortcutsActivity, list)
                        rebuildList()
                    }
                }
            })
        }

    // ── Add Shortcut ──────────────────────────────────────────────────────────

    private fun addButton(): View = TextView(this).apply {
        text = getString(R.string.shortcuts_add)
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#00897B"))
            cornerRadius = dp(10f)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { showAddShortcutDialog() }
    }

    private fun showAddShortcutDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(8))
        }
        val labelEdit = android.widget.EditText(this).apply {
            hint = getString(R.string.shortcuts_label_hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val urlEdit = android.widget.EditText(this).apply {
            hint = getString(R.string.shortcuts_url_hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        layout.addView(TextView(this).apply {
            text = getString(R.string.panel_label)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#888888"))
        })
        layout.addView(labelEdit)
        layout.addView(TextView(this).apply {
            text = getString(R.string.panel_url)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#888888"))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
        })
        layout.addView(urlEdit)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.shortcuts_add_title))
            .setView(layout)
            .setPositiveButton(getString(R.string.shortcuts_action_add)) { _, _ ->
                val label = labelEdit.text.toString().trim()
                val rawUrl = urlEdit.text.toString().trim()
                if (label.isEmpty() || rawUrl.isEmpty()) return@setPositiveButton
                val finalUrl = if (rawUrl.startsWith("http")) rawUrl else "https://$rawUrl"
                val list = AppSettings.rightPanelShortcuts(this).toMutableList()
                list.add(AppSettings.ShortcutDef(label, finalUrl))
                AppSettings.setRightPanelShortcuts(this, list)
                rebuildList()
            }
            .setNegativeButton(getString(R.string.shortcuts_action_cancel), null)
            .show()
    }

    private fun showEditShortcutDialog(index: Int, current: AppSettings.ShortcutDef) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(8))
        }
        val currentUrl = if (current.pkg.startsWith("http")) current.pkg
            else AppSettings.WEB_URLS[current.pkg] ?: current.pkg
        val labelEdit = android.widget.EditText(this).apply {
            hint = getString(R.string.shortcuts_label_hint)
            setText(current.label)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val urlEdit = android.widget.EditText(this).apply {
            hint = getString(R.string.shortcuts_url_hint)
            setText(currentUrl)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        layout.addView(TextView(this).apply {
            text = getString(R.string.panel_label)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#888888"))
        })
        layout.addView(labelEdit)
        layout.addView(TextView(this).apply {
            text = getString(R.string.panel_url)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#888888"))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
        })
        layout.addView(urlEdit)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.shortcuts_edit_title))
            .setView(layout)
            .setPositiveButton(getString(R.string.shortcuts_action_save)) { _, _ ->
                val label = labelEdit.text.toString().trim()
                val rawUrl = urlEdit.text.toString().trim()
                if (label.isEmpty() || rawUrl.isEmpty()) return@setPositiveButton
                val finalUrl = if (rawUrl.startsWith("http")) rawUrl else "https://$rawUrl"
                val list = AppSettings.rightPanelShortcuts(this).toMutableList()
                if (index < list.size) {
                    list[index] = AppSettings.ShortcutDef(label, finalUrl)
                    AppSettings.setRightPanelShortcuts(this, list)
                    rebuildList()
                }
            }
            .setNegativeButton(getString(R.string.shortcuts_action_cancel), null)
            .show()
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun hintText(): View = TextView(this).apply {
        text = getString(R.string.shortcuts_hint)
        textSize = 12f
        setTextColor(Color.parseColor("#888888"))
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics,
    ).toInt()

    private fun dp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics,
    )
}
