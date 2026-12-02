package dev.caraalink.mirror

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.caraalink.R
import dev.caraalink.settings.AppSettings

/**
 * Home panel shown on the secondary [android.hardware.display.VirtualDisplay] when
 * split screen is active.
 *
 * **Normal mode** — 2-column grid of quick-launch shortcuts. Tapping a tile opens
 * a WebView (see [AppSettings.WEB_URLS]) inline in the panel.
 *
 * **WebView mode** — a mini browser fills the panel.  "✕ Close" returns to the
 * grid; "< Back" navigates the WebView's history. Tapping any input / search box
 * raises the **in-panel custom keyboard** (the OS IME cannot attach to a
 * VirtualDisplay Presentation window, so we draw our own).
 *
 * **In-panel keyboard** — appears at the bottom of the screen when an input field
 * is focused. QWERTY rows + number row + Space/Close.  Keys inject text directly
 * into the focused element via `window.injectText()`; ⏎ also calls
 * `window.submitInput()` to submit the form.
 *
 * **Edit mode** (tap "Edit" in the header) — each tile shows a red ✕; a full-width
 * "+ Add App" row appears at the bottom.
 *
 * **App picker** — scrollable list of [AppSettings.WEB_URLS] apps not already pinned.
 *
 * Touch events arrive from [SecondaryDisplayView.forwardTouch] via the window's
 * decorView — normal click listeners work without any extra wiring.
 */
@SuppressLint("ViewConstructor")
class RightPanelPresentation(
    context: Context,
    display: Display,
    private val launchApp: (Intent) -> Unit,
) : Presentation(context, display) {

    // AppSettings.WEB_URLS is the single source of truth for web-capable apps.

    private val appContext = context.applicationContext
    private var editMode = false
    private lateinit var root: FrameLayout
    private var activeWebView: WebView? = null

    // ── Fullscreen video state ────────────────────────────────────────────────
    private var fullscreenView: View? = null

    // ── Custom keyboard state ─────────────────────────────────────────────────
    private var keyboardOverlay: View? = null
    private val keyboardBuf = StringBuilder()
    private var kbShift = false
    private var kbSymbols = false
    /** Receives the current buffer text on every keystroke. Defaults to WebView injection. */
    private var keyboardTarget: ((String) -> Unit)? = null
    /** Called on ⏎. Defaults to JS form-submit. */
    private var keyboardSubmit: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setBackgroundDrawable(
            GradientDrawable().apply { setColor(Color.parseColor("#0A0E12")) }
        )
        root = FrameLayout(context)
        setContentView(root)
        // Restore last open WebView URL (survives panel swap / presentation recreate).
        val lastUrl = AppSettings.lastWebViewUrl(appContext)
        if (lastUrl != null) showWebView(lastUrl) else showHome()
    }

    override fun onStop() {
        super.onStop()
        CookieManager.getInstance().flush()
        activeWebView?.destroy()
        activeWebView = null
    }

    // ── Mode switches ─────────────────────────────────────────────────────────

    private fun showHome() {
        dismissKeyboard()
        dismissFullscreen()
        CookieManager.getInstance().flush()
        AppSettings.setLastWebViewUrl(appContext, null)
        activeWebView?.destroy()
        activeWebView = null
        root.removeAllViews()
        root.addView(buildHome(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun showAppPicker() {
        dismissKeyboard()
        root.removeAllViews()
        root.addView(buildAppPicker(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun showWebView(url: String) {
        dismissKeyboard()
        dismissFullscreen()
        AppSettings.setLastWebViewUrl(appContext, url)
        activeWebView?.destroy()
        activeWebView = null
        root.removeAllViews()
        root.addView(buildWebView(url), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    // ── Home panel ────────────────────────────────────────────────────────────

    private fun buildHome(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))

        addView(homeHeader())
        addView(divider())

        val shortcuts = AppSettings.rightPanelShortcuts(appContext)
        addView(buildGrid(shortcuts))

        if (editMode) addView(addTile())
    }

    private fun homeHeader(): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(4)
        }

        addView(TextView(context).apply {
            text = context.getString(R.string.panel_title)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#5EEAD4"))
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })

        addView(TextView(context).apply {
            text = if (editMode) context.getString(R.string.panel_done) else context.getString(R.string.panel_edit)
            textSize = 13f
            setTextColor(Color.parseColor("#5EEAD4"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C2B34"))
                cornerRadius = dp(8f)
            }
            isClickable = true
            setOnClickListener {
                editMode = !editMode
                showHome()
            }
        })
    }

    // ── Shortcut grid ─────────────────────────────────────────────────────────

    private fun buildGrid(shortcuts: List<AppSettings.ShortcutDef>): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            var idx = 0
            for (row in shortcuts.chunked(2)) {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                    row.forEachIndexed { i, item ->
                        addView(
                            shortcutTile(item, idx++),
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                                if (i > 0) marginStart = dp(8)
                            },
                        )
                    }
                    if (row.size < 2) addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                })
            }
        }

    private fun shortcutTile(item: AppSettings.ShortcutDef, index: Int): View =
        FrameLayout(context).apply {
            val btn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(18), dp(8), dp(18))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1C2B34"))
                    cornerRadius = dp(12f)
                }
                isClickable = !editMode
                isFocusable = !editMode

                addView(TextView(context).apply {
                    text = item.label
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#E8F1F2"))
                    gravity = Gravity.CENTER
                })
                addView(TextView(context).apply {
                    text = "web"
                    textSize = 10f
                    setTextColor(Color.parseColor("#5EEAD4"))
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                })
                if (!editMode) setOnClickListener { launch(item) }
            }
            addView(btn, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

            if (editMode) {
                val sz = dp(22)
                addView(TextView(context).apply {
                    text = "x"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#C0392B"))
                        cornerRadius = (sz / 2).toFloat()
                    }
                    isClickable = true
                    setOnClickListener {
                        val list = AppSettings.rightPanelShortcuts(appContext).toMutableList()
                        list.removeAll { it.pkg == item.pkg }
                        AppSettings.setRightPanelShortcuts(appContext, list)
                        showHome()
                    }
                }, FrameLayout.LayoutParams(sz, sz, Gravity.TOP or Gravity.END).apply {
                    topMargin = -dp(4)
                    marginEnd = -dp(4)
                })
            }
        }

    private fun addTile(): View = TextView(context).apply {
        text = context.getString(R.string.panel_add_app)
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#5EEAD4"))
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(18), dp(8), dp(18))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#0F1B22"))
            cornerRadius = dp(12f)
            setStroke(dp(1), Color.parseColor("#2A3F4A"))
        }
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
        }
        setOnClickListener { showAppPicker() }
    }

    // ── Web view ──────────────────────────────────────────────────────────────

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(url: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.parseColor("#0A0E12"))

        // Navigation bar
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0A0E12"))
            setPadding(dp(8), dp(6), dp(8), dp(6))

            addView(TextView(context).apply {
                text = context.getString(R.string.panel_close_btn)
                textSize = 13f
                setTextColor(Color.parseColor("#5EEAD4"))
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1C2B34"))
                    cornerRadius = dp(8f)
                }
                isClickable = true
                setOnClickListener { showHome() }
            })

            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

            addView(TextView(context).apply {
                text = context.getString(R.string.panel_back)
                textSize = 13f
                setTextColor(Color.parseColor("#5EEAD4"))
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1C2B34"))
                    cornerRadius = dp(8f)
                }
                isClickable = true
                setOnClickListener {
                    val wv = activeWebView ?: return@setOnClickListener
                    if (wv.canGoBack()) wv.goBack() else showHome()
                }
            })
        })

        addView(View(context).apply {
            setBackgroundColor(Color.parseColor("#1C2B34"))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1)
        })

        // Declare wv before the JS interface so the closure can reference it.
        val wv = WebView(context)
        wv.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.databaseEnabled = true
        // Persist cookies and login sessions across panel recreations (e.g. panel swap).
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)
        wv.settings.mediaPlaybackRequiresUserGesture = false
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.settings.setSupportZoom(true)
        wv.settings.builtInZoomControls = true
        wv.settings.displayZoomControls = false
        wv.settings.textZoom = 100
        wv.settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 11; Pixel 5) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

        // JS bridge: when any input/textarea gains focus the page calls
        // showKeyboard(currentValue). We respond by drawing our own keyboard
        // widget inside the Presentation — the OS IME can't attach to a
        // VirtualDisplay Presentation window so we handle input ourselves.
        wv.addJavascriptInterface(object : Any() {
            @android.webkit.JavascriptInterface
            fun showKeyboard(initialValue: String) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    showCustomKeyboard(initialValue)
                }
            }
        }, "AndroidKeyboard")

        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                // Inject helpers once per page (guard against SPA re-fires).
                // injectText:  set the focused input's value and fire input/change events.
                // submitInput: submit the focused input's form (or fire Enter keydown).
                // focusin listener: call back to show our keyboard.
                view.evaluateJavascript("""
                    (function() {
                        if (window.__kbReady) return;
                        window.__kbReady = true;

                        window.injectText = function(text) {
                            var el = document.activeElement;
                            if (!el) return;
                            if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
                                try {
                                    var setter = Object.getOwnPropertyDescriptor(
                                        window.HTMLInputElement.prototype, 'value').set;
                                    setter.call(el, text);
                                } catch(e) { el.value = text; }
                                el.dispatchEvent(new Event('input',  {bubbles:true}));
                                el.dispatchEvent(new Event('change', {bubbles:true}));
                            } else if (el.isContentEditable) {
                                el.textContent = text;
                                el.dispatchEvent(new Event('input', {bubbles:true}));
                            }
                        };

                        window.submitInput = function() {
                            var el = document.activeElement;
                            if (!el) return;
                            var form = el.closest ? el.closest('form') : null;
                            if (form) {
                                form.submit();
                            } else {
                                el.dispatchEvent(new KeyboardEvent('keydown',
                                    {key:'Enter', keyCode:13, bubbles:true}));
                                el.dispatchEvent(new KeyboardEvent('keypress',
                                    {key:'Enter', keyCode:13, bubbles:true}));
                                el.dispatchEvent(new KeyboardEvent('keyup',
                                    {key:'Enter', keyCode:13, bubbles:true}));
                            }
                        };

                        document.addEventListener('focusin', function(e) {
                            var t = e.target;
                            if (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' ||
                                    t.getAttribute('contenteditable') != null) {
                                var v = t.value || t.textContent || '';
                                if (typeof AndroidKeyboard !== 'undefined') {
                                    AndroidKeyboard.showKeyboard(v);
                                }
                            }
                        }, true);
                    })();
                """.trimIndent(), null)
            }
        }

        // Grant mic/camera so voice search works (app holds RECORD_AUDIO).
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                val allowed = request.resources.filter {
                    it == android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                    it == android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE
                }.toTypedArray()
                if (allowed.isNotEmpty()) request.grant(allowed) else request.deny()
            }

            // Full-screen video (YouTube, etc.): show the custom view full-panel.
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                dismissFullscreen()
                val container = FrameLayout(context).apply {
                    setBackgroundColor(Color.BLACK)
                    addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    // ✕ button to exit fullscreen
                    addView(TextView(context).apply {
                        text = "✕"
                        textSize = 20f
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        val p = dp(10)
                        setPadding(p, p, p, p)
                        background = GradientDrawable().apply {
                            setColor(Color.argb(180, 0, 0, 0))
                            cornerRadius = dp(30f)
                        }
                        isClickable = true
                        setOnClickListener { callback.onCustomViewHidden() }
                    }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
                        val m = dp(12); setMargins(m, m, m, m)
                    })
                }
                root.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                fullscreenView = container
            }

            override fun onHideCustomView() {
                dismissFullscreen()
            }
        }

        wv.loadUrl(url)
        activeWebView = wv
        addView(wv)
    }

    // ── Custom keyboard ───────────────────────────────────────────────────────

    /**
     * Shows the in-panel keyboard.
     * [onChanged] — called on every keystroke with the current buffer; defaults to WebView injection.
     * [onSubmit]  — called on ⏎; defaults to JS form-submit; pass empty lambda to skip submit.
     */
    private fun showCustomKeyboard(
        initialValue: String,
        onChanged: ((String) -> Unit)? = null,
        onSubmit: (() -> Unit)? = null,
    ) {
        keyboardBuf.clear()
        keyboardBuf.append(initialValue)
        kbShift = false
        kbSymbols = false
        keyboardTarget = onChanged ?: { injectToWebView() }
        keyboardSubmit = onSubmit ?: {
            activeWebView?.evaluateJavascript("window.submitInput && window.submitInput()", null)
        }
        dismissKeyboard()
        val kb = buildKeyboard()
        root.addView(kb, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        keyboardOverlay = kb
    }

    private fun dismissKeyboard() {
        keyboardOverlay?.let { root.removeView(it) }
        keyboardOverlay = null
    }

    private fun dismissFullscreen() {
        fullscreenView?.let { root.removeView(it) }
        fullscreenView = null
    }

    /** Rebuilds and replaces the keyboard in-place (used when shift toggles). */
    private fun rebuildKeyboard() {
        val old = keyboardOverlay ?: return
        val lp = old.layoutParams
        root.removeView(old)
        val kb = buildKeyboard()
        root.addView(kb, lp)
        keyboardOverlay = kb
    }

    private fun onKeyTap(key: String) {
        when (key) {
            "⌫" -> if (keyboardBuf.isNotEmpty()) keyboardBuf.deleteCharAt(keyboardBuf.length - 1)
            "⇧" -> { kbShift = !kbShift; rebuildKeyboard(); return }
            "?123" -> { kbSymbols = true; kbShift = false; rebuildKeyboard(); return }
            "ABC" -> { kbSymbols = false; kbShift = false; rebuildKeyboard(); return }
            " " -> keyboardBuf.append(' ')
            "⏎" -> {
                keyboardTarget?.invoke(keyboardBuf.toString())
                keyboardSubmit?.invoke()
                dismissKeyboard()
                return
            }
            "✕" -> { dismissKeyboard(); return }
            else -> {
                keyboardBuf.append(if (kbSymbols) key else if (kbShift) key.uppercase() else key.lowercase())
                if (kbShift) { kbShift = false; rebuildKeyboard() }
            }
        }
        keyboardTarget?.invoke(keyboardBuf.toString())
        // Update the text display line inside the existing keyboard overlay
        (keyboardOverlay?.tag as? TextView)?.text = keyboardBuf.toString().ifEmpty { "…" }
    }

    private fun injectToWebView() {
        val escaped = keyboardBuf.toString()
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
        activeWebView?.evaluateJavascript(
            "window.injectText && window.injectText('$escaped')", null)
    }

    private fun buildKeyboard(): View {
        val rows = when {
            kbSymbols -> listOf(
                listOf("!","@","#","$","%","^","&","*","(", ")"),
                listOf("-","_","+","=","[","]","{","}",";"),
                listOf("/","\\","|","~","<",">",",",":","'"),
            )
            kbShift -> listOf(
                listOf("Q","W","E","R","T","Y","U","I","O","P"),
                listOf("A","S","D","F","G","H","J","K","L"),
                listOf("Z","X","C","V","B","N","M",".","?"),
            )
            else -> listOf(
                listOf("q","w","e","r","t","y","u","i","o","p"),
                listOf("a","s","d","f","g","h","j","k","l"),
                listOf("z","x","c","v","b","n","m",".","?"),
            )
        }

        // Text display TextView stored as the overlay's tag so onKeyTap can update it.
        val displayTv = TextView(context).apply {
            text = keyboardBuf.toString().ifEmpty { "…" }
            textSize = 13f
            setTextColor(Color.parseColor("#E8F1F2"))
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            setPadding(dp(8), 0, dp(8), 0)
        }

        return LinearLayout(context).apply {
            tag = displayTv          // back-reference so onKeyTap can refresh it
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0E12"))
            // Top border
            addView(View(context).apply {
                setBackgroundColor(Color.parseColor("#2A3F4A"))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1))
            })

            // Current text row
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#0F1B22"))
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(displayTv)
                addView(kbKey("⌫", Color.parseColor("#C0392B"), dp(40), dp(32)))
            })

            // Letter rows
            rows.forEach { row -> addView(kbRow(row)) }

            // Number row
            addView(kbRow(listOf("1","2","3","4","5","6","7","8","9","0")))

            // Bottom: shift / space / enter / close
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(2), dp(2), dp(2), dp(6))
                gravity = Gravity.CENTER_VERTICAL

                addView(kbKey(
                    "⇧",
                    if (kbShift) Color.parseColor("#5EEAD4") else Color.parseColor("#2A3F4A"),
                    dp(40), dp(38),
                ).apply {
                    if (kbShift) setTextColor(Color.parseColor("#0A0E12"))
                })

                addView(kbKey(
                    if (kbSymbols) "ABC" else "?123",
                    if (kbSymbols) Color.parseColor("#5EEAD4") else Color.parseColor("#2A3F4A"),
                    dp(44), dp(38),
                ).apply {
                    if (kbSymbols) setTextColor(Color.parseColor("#0A0E12"))
                })

                addView(TextView(context).apply {
                    text = context.getString(R.string.kb_space)
                    textSize = 13f
                    setTextColor(Color.parseColor("#E8F1F2"))
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1C2B34"))
                        cornerRadius = dp(5f)
                    }
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginStart = dp(2); marginEnd = dp(2)
                    }
                    setOnClickListener { onKeyTap(" ") }
                })

                addView(kbKey("⏎", Color.parseColor("#5EEAD4"), dp(40), dp(38)).apply {
                    setTextColor(Color.parseColor("#0A0E12"))
                })
                addView(kbKey("✕", Color.parseColor("#C0392B"), dp(40), dp(38)))
            })
        }
    }

    private fun kbRow(keys: List<String>): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(2), dp(2), dp(2), 0)
        keys.forEach { k ->
            addView(
                kbKey(k),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginStart = dp(1); marginEnd = dp(1)
                },
            )
        }
    }

    private fun kbKey(
        label: String,
        bgColor: Int = Color.parseColor("#1C2B34"),
        minW: Int = dp(26),
        minH: Int = dp(36),
    ): TextView = TextView(context).apply {
        text = label
        textSize = 13f
        setTextColor(Color.parseColor("#E8F1F2"))
        gravity = Gravity.CENTER
        minimumWidth = minW
        minimumHeight = minH
        setPadding(dp(2), dp(8), dp(2), dp(8))
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(5f)
        }
        isClickable = true
        setOnClickListener { onKeyTap(label) }
    }

    // ── Add shortcut form ─────────────────────────────────────────────────────

    private fun buildAppPicker(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))

        // Header
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) }
            addView(TextView(context).apply {
                text = context.getString(R.string.panel_back)
                textSize = 13f
                setTextColor(Color.parseColor("#5EEAD4"))
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply { setColor(Color.parseColor("#1C2B34")); cornerRadius = dp(8f) }
                isClickable = true
                setOnClickListener { showHome() }
            })
            addView(TextView(context).apply {
                text = context.getString(R.string.panel_add_shortcut_title)
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#5EEAD4"))
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) }
            })
        })
        addView(divider())

        val labelPlaceholder = context.getString(R.string.panel_label_placeholder)
        val urlPlaceholder   = context.getString(R.string.panel_url_placeholder)

        fun fieldTv(placeholder: String): TextView = TextView(context).apply {
            text = placeholder
            textSize = 14f
            setTextColor(Color.parseColor("#5B7F8A"))
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1B22"))
                setStroke(dp(1), Color.parseColor("#2A3F4A"))
                cornerRadius = dp(8f)
            }
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(14) }
        }

        fun sectionHeader(text: String): TextView = TextView(context).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#5EEAD4"))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) }
        }

        addView(sectionHeader(context.getString(R.string.panel_label)))
        val labelTv = fieldTv(labelPlaceholder)
        addView(labelTv)

        addView(sectionHeader(context.getString(R.string.panel_url)))
        val urlTv = fieldTv(urlPlaceholder)
        addView(urlTv)

        // Keyboard wiring: each field tap opens the keyboard bound to that field's TextView.
        fun bindField(tv: TextView, placeholder: String) {
            tv.setOnClickListener {
                val cur = if (tv.text.toString() == placeholder) "" else tv.text.toString()
                showCustomKeyboard(cur, onChanged = { text ->
                    if (text.isEmpty()) { tv.text = placeholder; tv.setTextColor(Color.parseColor("#5B7F8A")) }
                    else                { tv.text = text;        tv.setTextColor(Color.parseColor("#E8F1F2")) }
                }, onSubmit = {})  // ⏎ just dismisses — user taps "Add Shortcut" to confirm
            }
        }
        bindField(labelTv, labelPlaceholder)
        bindField(urlTv,   urlPlaceholder)

        // Add button
        addView(TextView(context).apply {
            text = context.getString(R.string.panel_add_shortcut_title)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0A0E12"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(16), dp(8), dp(16))
            background = GradientDrawable().apply { setColor(Color.parseColor("#5EEAD4")); cornerRadius = dp(12f) }
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
            setOnClickListener {
                val label = labelTv.text.toString().trim().takeIf { it != labelPlaceholder.trim() && it.isNotEmpty() } ?: return@setOnClickListener
                val rawUrl = urlTv.text.toString().trim().takeIf { it != urlPlaceholder.trim() && it.isNotEmpty() } ?: return@setOnClickListener
                val finalUrl = if (rawUrl.startsWith("http")) rawUrl else "https://$rawUrl"
                val list = AppSettings.rightPanelShortcuts(appContext).toMutableList()
                // Store the URL as the pkg field — launch() recognises "http..." as a direct URL.
                list.add(AppSettings.ShortcutDef(label, finalUrl))
                AppSettings.setRightPanelShortcuts(appContext, list)
                editMode = true
                showHome()
            }
        })
    }

    // ── Launch logic ──────────────────────────────────────────────────────────

    private fun launch(item: AppSettings.ShortcutDef) {
        // Custom shortcuts store the URL directly in the pkg field (starts with "http").
        val url = if (item.pkg.startsWith("http")) item.pkg else AppSettings.WEB_URLS[item.pkg] ?: return
        showWebView(url)
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun divider(): View = View(context).apply {
        setBackgroundColor(Color.parseColor("#1C2B34"))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { bottomMargin = dp(16) }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics,
    ).toInt()

    private fun dp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics,
    )
}
