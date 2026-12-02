package dev.caraalink.settings

import dev.caraalink.wireless.RememberedCar
import android.content.Context
import androidx.preference.PreferenceManager

/**
 * Typed reads over the preferences declared in res/xml/root_preferences.xml.
 * Nothing in the capture/protocol pipeline consumes these yet — they're wired
 * up as that code lands (see claude/roadmap.md Phase 2/3). Keys here must
 * stay in sync with root_preferences.xml.
 */
object AppSettings {

    enum class ResolutionMode { AUTO, CUSTOM }
    enum class UsbRoleOverride { AUTO, FORCE_ACCESSORY, FORCE_HOST }
    enum class AaAudioRoute { BT_PREFERRED, DEVICE_ONLY, PHONE_DIRECT }
    enum class CarOrientation { AUTO, LANDSCAPE, PORTRAIT }
    enum class AaFillMode { FIT, FILL }

    private fun prefs(context: Context) =
        PreferenceManager.getDefaultSharedPreferences(context)

    fun setupComplete(context: Context): Boolean = prefs(context).getBoolean("setup_complete", false)
    fun setSetupComplete(context: Context, value: Boolean) = prefs(context).edit().putBoolean("setup_complete", value).apply()
    fun devModeConfirmed(context: Context): Boolean = prefs(context).getBoolean("dev_mode_confirmed", false)
    fun setDevModeConfirmed(context: Context, value: Boolean) = prefs(context).edit().putBoolean("dev_mode_confirmed", value).apply()
    fun carConnectedOnce(context: Context): Boolean = prefs(context).getBoolean("car_connected_once", false)
    fun setCarConnectedOnce(context: Context) = prefs(context).edit().putBoolean("car_connected_once", true).apply()

    fun supportHelped(context: Context): Boolean = prefs(context).getBoolean("support_helped", false)
    fun setSupportHelped(context: Context) = prefs(context).edit().putBoolean("support_helped", true).apply()
    fun supported(context: Context): Boolean = prefs(context).getBoolean("support_supported", false)
    fun setSupported(context: Context) = prefs(context).edit().putBoolean("support_supported", true).apply()
    fun supportPopupShownAt(context: Context): Long = prefs(context).getLong("support_popup_shown_at", 0L)
    fun setSupportPopupShownAt(context: Context, at: Long) = prefs(context).edit().putLong("support_popup_shown_at", at).apply()
    fun supportCarPageShownAt(context: Context): Long = prefs(context).getLong("support_car_page_shown_at", 0L)
    fun setSupportCarPageShownAt(context: Context, at: Long) = prefs(context).edit().putLong("support_car_page_shown_at", at).apply()

    /** Developer tools: as if Android Auto just worked and no ask was ever shown. */
    fun resetSupportAsks(context: Context) = prefs(context).edit()
        .putBoolean("support_helped", true).putBoolean("support_supported", false)
        .putLong("support_popup_shown_at", 0L).putLong("support_car_page_shown_at", 0L).apply()

    fun wirelessCar(context: Context): RememberedCar? {
        val p = prefs(context)
        val address = p.getString("wireless_car_address", null) ?: return null
        return RememberedCar(p.getString("wireless_car_name", null) ?: address, address)
    }

    fun setWirelessCar(context: Context, car: RememberedCar?) = prefs(context).edit()
        .putString("wireless_car_name", car?.name).putString("wireless_car_address", car?.address).apply()

    fun resolutionMode(context: Context): ResolutionMode =
        when (prefs(context).getString("video_resolution_mode", "auto")) {
            "custom" -> ResolutionMode.CUSTOM
            else -> ResolutionMode.AUTO
        }

    /** Only meaningful when [resolutionMode] is CUSTOM; null falls back to AUTO behavior. */
    fun customResolution(context: Context): Pair<Int, Int>? {
        val w = prefs(context).getString("video_resolution_custom_width", null)?.toIntOrNull()
        val h = prefs(context).getString("video_resolution_custom_height", null)?.toIntOrNull()
        return if (w != null && h != null) w to h else null
    }

    /**
     * Shape of the actual head unit panel -- picks which AA resolution set
     * is valid. Defaults to AUTO, which goes by what the car itself reported
     * in its `CONFIG_CAPTURE` ([dev.caraalink.link.CarScreenInfo]); the
     * manual landscape/portrait options stay for when that hasn't happened
     * yet (e.g. the on-phone preview before ever connecting to a car) or the
     * car is wrong/unavailable.
     */
    fun carOrientation(context: Context): CarOrientation =
        when (prefs(context).getString("car_orientation", "auto")) {
            "landscape" -> CarOrientation.LANDSCAPE
            "portrait" -> CarOrientation.PORTRAIT
            else -> CarOrientation.AUTO
        }

    fun frameRate(context: Context): Int =
        prefs(context).getString("video_frame_rate", "30")?.toIntOrNull() ?: 30

    fun videoBitrateKbps(context: Context): Int =
        prefs(context).getString("video_bitrate_kbps", "6000")?.toIntOrNull() ?: 6000

    /**
     * Auto-detect replicates the exact formula CarDisplay.attach() already
     * uses for the car's own virtual display -- scaled off the video's own
     * [width]x[height], not the phone's screen density (that sized the car
     * home screen correctly; the phone's own density has nothing to do with
     * how big things render on the car's panel). Manual is a straight AA
     * `density` value.
     */
    fun videoDpi(context: Context, width: Int, height: Int): Int {
        if (videoDpiAuto(context)) {
            return (minOf(width, height) / 720f * 213).toInt().coerceIn(120, 320)
        }
        return manualVideoDpi(context)
    }

    /** True if the auto-DPI formula is in use; false means a manual value was set. */
    fun videoDpiAuto(context: Context): Boolean = prefs(context).getBoolean("video_dpi_auto", true)

    fun manualVideoDpi(context: Context): Int =
        prefs(context).getString("video_dpi_manual", "160")?.toIntOrNull() ?: 160

    fun audioSampleRateHz(context: Context): Int =
        prefs(context).getString("audio_sample_rate", "48000")?.toIntOrNull() ?: 48000

    fun audioStereo(context: Context): Boolean =
        prefs(context).getBoolean("audio_stereo", true)

    fun autoReconnectUsb(context: Context): Boolean =
        prefs(context).getBoolean("auto_reconnect_usb", true)

    /** Debug-only. USB role is CONFIRMED (phone = accessory) — see claude/roadmap.md. */
    fun usbRoleOverride(context: Context): UsbRoleOverride =
        when (prefs(context).getString("usb_role_override", "auto")) {
            "accessory" -> UsbRoleOverride.FORCE_ACCESSORY
            "host" -> UsbRoleOverride.FORCE_HOST
            else -> UsbRoleOverride.AUTO
        }

    fun verboseLogging(context: Context): Boolean =
        prefs(context).getBoolean("debug_verbose_logging", false)

    fun debugOverlay(context: Context): Boolean =
        prefs(context).getBoolean("debug_overlay", false)

    fun autoSaveCrashLog(context: Context): Boolean =
        prefs(context).getBoolean("auto_save_crash_log", true)

    /**
     * When on (default), `AaServiceDiscovery.configFromSettings()` computes
     * `width_margin`/`height_margin` automatically from the car's real
     * reported screen size (CarScreenInfo) vs. the chosen AA resolution's
     * aspect ratio, instead of leaving it at 0 (plain letterbox/pillarbox)
     * or requiring a manually-typed debug value. The per-side-vs-total
     * semantics of the wire field are still unconfirmed (claude/roadmap.md)
     * -- turn this off if a live test shows the crop going the wrong way.
     */
    fun aaAutoCrop(context: Context): Boolean =
        prefs(context).getBoolean("aa_auto_crop", true)

    /**
     * Separate from Custom resolution (which is an exact owner-typed WxH):
     * a one-tap "send AA a smaller frame" toggle. AA's own adaptive bitrate
     * is out of our control (confirmed: no bitrate field in its
     * VideoConfiguration proto at all -- see AaServiceDiscovery docs), so
     * the one lever left for blockiness is fewer pixels per frame at the
     * same bitrate. Only applies to the plain auto-resolution path --
     * Custom resolution still wins outright when it's set.
     */
    fun videoDownscale720p(context: Context): Boolean =
        prefs(context).getBoolean("video_downscale_720p", true)

    /** Moves every install once onto 720p at 30 fps, which tested much faster than 1080p at 60. */
    fun applyFastVideoDefaults(context: Context) {
        val p = prefs(context)
        if (p.getBoolean("fast_video_defaults", false)) return
        p.edit().putBoolean("video_downscale_720p", true).putString("video_frame_rate", "30")
            .putBoolean("fast_video_defaults", true).apply()
    }

    /**
     * AA only offers 9 fixed resolutions (see AaServiceDiscovery), none of
     * which matches CarbitLink's own 2.67:1 panel (confirmed: 1920x720) --
     * so AA's video can never exactly fill that screen no matter which of
     * the 9 is picked. FIT (default) letterboxes/pillarboxes so nothing is
     * ever cropped; FILL scales up to cover the whole panel at the cost of
     * clipping some of AA's UI off the top/bottom or sides.
     */
    fun aaFillMode(context: Context): AaFillMode =
        when (prefs(context).getString("aa_fill_mode", "fit")) {
            "fill" -> AaFillMode.FILL
            else -> AaFillMode.FIT
        }

    fun aaAudioRoute(context: Context): AaAudioRoute =
        when (prefs(context).getString("aa_audio_route", "phone_direct")) {
            "device_only" -> AaAudioRoute.DEVICE_ONLY
            "bt_preferred" -> AaAudioRoute.BT_PREFERRED
            else -> AaAudioRoute.PHONE_DIRECT
        }

    fun updateAutoCheck(context: Context): Boolean =
        prefs(context).getBoolean("update_auto_check", true)

    /** True once we have shown the "disable battery optimisation" system prompt. */
    fun batteryOptAsked(context: Context): Boolean = prefs(context).getBoolean("battery_opt_asked", false)
    fun setBatteryOptAsked(context: Context) = prefs(context).edit().putBoolean("battery_opt_asked", true).apply()

    // ── Split screen ──────────────────────────────────────────────────────────

    /** True when the car screen should be split into an AA panel and a second panel. */
    fun splitScreenEnabled(context: Context): Boolean =
        prefs(context).getBoolean("split_screen_enabled", false)

    /**
     * Fraction of the screen width given to the AA (left) panel, 0.2–0.8.
     * Defaults to 0.6 (60 % AA / 40 % second panel).
     * Updated live as the user drags the divider.
     */
    fun splitScreenRatio(context: Context): Float =
        prefs(context).getFloat("split_screen_ratio", 0.6f)

    fun setSplitScreenRatio(context: Context, ratio: Float) =
        prefs(context).edit().putFloat("split_screen_ratio", ratio).apply()

    fun setSplitScreenEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("split_screen_enabled", enabled).apply()

    /**
     * When true, the right panel (app panel / WebView) is on the LEFT and
     * Android Auto is on the RIGHT. Default false (AA left, app panel right).
     */
    fun splitSwapped(context: Context): Boolean =
        prefs(context).getBoolean("split_swapped", false)

    fun setSplitSwapped(context: Context, swapped: Boolean) =
        prefs(context).edit().putBoolean("split_swapped", swapped).apply()

    fun setAaFillMode(context: Context, mode: AaFillMode) =
        prefs(context).edit().putString("aa_fill_mode", when (mode) {
            AaFillMode.FILL -> "fill"
            AaFillMode.FIT -> "fit"
        }).apply()

    fun setFrameRate(context: Context, fps: Int) =
        prefs(context).edit().putString("video_frame_rate", fps.toString()).apply()

    // ── App panel (right panel) ───────────────────────────────────────────────

    /**
     * True when the right split panel should show the independent app panel
     * ([dev.caraalink.mirror.SecondaryDisplayView] with
     * [dev.caraalink.mirror.RightPanelPresentation] as its default home screen).
     */
    fun appPanelEnabled(context: Context): Boolean =
        prefs(context).getBoolean("phone_mirror_enabled", false)

    fun setAppPanelEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("phone_mirror_enabled", enabled).apply()

    // ── WebView session persistence ───────────────────────────────────────────

    /** URL of the last WebView opened in the right panel; null when home grid is shown. */
    fun lastWebViewUrl(context: Context): String? = prefs(context).getString("last_webview_url", null)
    fun setLastWebViewUrl(context: Context, url: String?) =
        prefs(context).edit().putString("last_webview_url", url).apply()

    // ── Right panel shortcuts ─────────────────────────────────────────────────

    data class ShortcutDef(val label: String, val pkg: String)

    /**
     * Package → mobile web URL for every app the right panel supports.
     * This is the single source of truth: only apps listed here can appear as
     * shortcuts (the grid, the picker, and the migration all filter by this map).
     */
    val WEB_URLS = mapOf(
        "com.google.android.youtube"              to "https://m.youtube.com",
        "com.google.android.googlequicksearchbox" to "https://www.google.com",
        "com.spotify.music"                       to "https://open.spotify.com",
        "com.netflix.mediaclient"                 to "https://www.netflix.com",
        "com.twitter.android"                     to "https://x.com",
        "com.instagram.android"                   to "https://www.instagram.com",
        "com.facebook.katana"                     to "https://m.facebook.com",
        "com.google.android.apps.youtube.music"   to "https://music.youtube.com",
        "com.amazon.mShop.android.shopping"       to "https://m.amazon.com",
    )

    /**
     * Ordered list of app shortcuts shown in [dev.caraalink.mirror.RightPanelPresentation].
     * Falls back to [defaultShortcuts] when no custom list has been saved yet.
     * On every version bump, new defaults are merged in and any entry whose
     * package is no longer in [WEB_URLS] is stripped out.
     */
    fun rightPanelShortcuts(context: Context): List<ShortcutDef> {
        val p = prefs(context)
        val pm = context.packageManager
        val json = p.getString("right_panel_shortcuts", null)
            ?: return defaultShortcuts().filter { pm.getLaunchIntentForPackage(it.pkg) != null }

        val saved = try {
            val arr = org.json.JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ShortcutDef(o.getString("label"), o.getString("pkg"))
            }
        } catch (_: Exception) {
            return defaultShortcuts().filter { pm.getLaunchIntentForPackage(it.pkg) != null }
        }

        // On version bump: merge new defaults in, strip anything not in WEB_URLS.
        val appliedVersion = p.getInt("shortcuts_defaults_version", 1)
        val merged = if (appliedVersion < SHORTCUTS_DEFAULTS_VERSION) {
            val existingPkgs = saved.map { it.pkg }.toSet()
            val toAdd = defaultShortcuts().filter { it.pkg !in existingPkgs }
            // Keep custom shortcuts (pkg is a URL) and known WEB_URLS entries.
            val result = (saved + toAdd).filter { it.pkg.startsWith("http") || WEB_URLS.containsKey(it.pkg) }
            setRightPanelShortcuts(context, result)
            p.edit().putInt("shortcuts_defaults_version", SHORTCUTS_DEFAULTS_VERSION).apply()
            result
        } else {
            saved
        }

        // Custom shortcuts (pkg starts with "http") always pass the install check.
        return merged.filter { it.pkg.startsWith("http") || pm.getLaunchIntentForPackage(it.pkg) != null }
    }

    fun setRightPanelShortcuts(context: Context, shortcuts: List<ShortcutDef>) {
        val arr = org.json.JSONArray()
        shortcuts.forEach { s ->
            arr.put(org.json.JSONObject().put("label", s.label).put("pkg", s.pkg))
        }
        prefs(context).edit().putString("right_panel_shortcuts", arr.toString()).apply()
    }

    private fun defaultShortcuts() = listOf(
        ShortcutDef("YouTube",   "com.google.android.youtube"),
        ShortcutDef("Google",    "com.google.android.googlequicksearchbox"),
        ShortcutDef("Spotify",   "com.spotify.music"),
        ShortcutDef("Netflix",   "com.netflix.mediaclient"),
        ShortcutDef("Instagram", "com.instagram.android"),
        ShortcutDef("Twitter",   "com.twitter.android"),
        ShortcutDef("Facebook",  "com.facebook.katana"),
        ShortcutDef("YT Music",  "com.google.android.apps.youtube.music"),
        ShortcutDef("Amazon",    "com.amazon.mShop.android.shopping"),
    )

    private const val SHORTCUTS_DEFAULTS_VERSION = 5
}
