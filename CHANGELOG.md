# AA-Bridge Feature Changelog

This file tracks all feature additions and modifications made to AA-Bridge beyond the original codebase.
Update this file whenever a feature is changed, extended, or removed.

---

## [2026-12-01] Split Screen + Independent Right Panel

### Overview
Added a fully independent split-screen mode: Android Auto on the left, a secondary VirtualDisplay on the right. The user can drag the divider, collapse either side, and control everything from the HU display without touching the phone.

---

### New Files

| File | Purpose |
|------|---------|
| `app/.../video/SplitLayout.kt` | Custom `ViewGroup` that renders two side-by-side panels with a draggable teal divider. Collapses when either side is dragged below 10% of total width. |
| `app/.../video/HuSettingsOverlay.kt` | Semi-transparent right-side settings panel shown over the HU display. Opened by the ⚙ gear button. Writes `AppSettings` immediately on toggle. Sections: Split Screen, Right Panel, Video Fill, Frame Rate. |
| `app/.../mirror/SecondaryDisplayView.kt` | `FrameLayout` that owns a secondary `VirtualDisplay` (`FLAG_PUBLIC | FLAG_OWN_CONTENT_ONLY`). Shows `RightPanelPresentation` as its default content. Forwards multi-pointer touch events (scaled from TextureView coords) to `presentation.window.decorView`. |
| `app/.../mirror/RightPanelPresentation.kt` | `Presentation` running on the secondary VirtualDisplay. Shows a 2-column shortcut grid in normal mode. Edit mode: per-shortcut remove (✕) buttons + "+ Add App" row. App picker: scrollable list of installed launchable apps filtered to exclude already-added ones. All changes persist to `AppSettings.rightPanelShortcuts`. |
| `app/.../mirror/RightPanelShortcutsActivity.kt` | Phone-side settings screen (launched from Settings → Split Screen → Right panel shortcuts). Lists current shortcuts with Remove buttons; "Add App" opens an `AlertDialog` with installed apps. |
| `app/.../mirror/PhoneMirrorView.kt` | *(Superseded — do not use)* MediaProjection mirror approach. Kept in tree but no longer wired into `CarSession`. Use `SecondaryDisplayView` instead. |
| `app/.../mirror/MediaProjectionHolder.kt` | *(Superseded — do not use)* Companion to `PhoneMirrorView`. Still referenced by `MainActivity` and `UsbLinkForegroundService` for the MediaProjection consent flow but the right panel no longer uses it. |

---

### Modified Files

#### `app/.../video/SplitLayout.kt`
- Clamp changed from `[0.2, 0.8]` → `[0.1, 0.9]`
- `applyDrag` now clamps to `[0.0, 1.0]` (collapse zone is reachable)
- Added `COLLAPSE_THRESHOLD = 0.1f` and `isCollapsing(ratio): Boolean` in companion
- Added `onCollapse: (() -> Unit)?` constructor parameter
- `ACTION_UP`: fires `onCollapse` instead of `onRatioChanged` when ratio < threshold

#### `app/.../video/AaCarPresentation.kt`
- Wraps content in an outer `FrameLayout` so the gear button can float over everything
- Gear button (⚙, bottom-right) opens `HuSettingsOverlay`
- Added `onCollapse` and `onSettingsNeedReload` constructor parameters; both are forwarded through `SplitLayout` / overlay callbacks
- Right panel is populated via `onRightPanel: ((FrameLayout) -> Unit)?`

#### `app/.../video/CarStatusPresentation.kt`
- Same gear button added (no-op overlay callbacks since no AA session is active)

#### `app/.../video/CarDisplay.kt`
- `showAa()` now accepts `onCollapse`, `onSettingsNeedReload`, `onRightPanel` and passes them to `AaCarPresentation`

#### `app/.../link/CarSession.kt`
- `showAaSurface()` reads `splitScreenEnabled` and `appPanelEnabled`
- `onRightPanel`: creates `SecondaryDisplayView` when app panel is enabled, stored as `secondaryView`
- `onCollapse`: calls `secondaryView?.release()`, disables split in prefs, calls `showAaSurface()`
- `onSettingsNeedReload`: calls `secondaryView?.release()`, calls `showAaSurface()`

#### `app/.../settings/AppSettings.kt`
- `phoneMirrorEnabled` / `setPhoneMirrorEnabled` → renamed to `appPanelEnabled` / `setAppPanelEnabled` (same pref key `phone_mirror_enabled` for backward compat)
- Added `setSplitScreenEnabled`, `setAaFillMode`, `setFrameRate` write helpers
- Added `ShortcutDef(label, pkg)` data class
- Added `rightPanelShortcuts(context)` — reads JSON from prefs, falls back to `defaultShortcuts()`
- Added `setRightPanelShortcuts(context, list)` — serialises list to JSON
- Default shortcuts: Maps, YouTube, Spotify, Chrome, Camera, Gallery

#### `app/.../video/SplitPreviewActivity.kt`
- `onCollapse` wired: shows toast, disables split, calls `finish()`
- Gear button added to preview root

#### `app/.../settings/SettingsActivity.kt`
- `right_panel_shortcuts` preference click → launches `RightPanelShortcutsActivity`

#### `app/src/main/res/xml/root_preferences.xml`
- Added `Split Screen` category: `split_screen_enabled`, `phone_mirror_enabled` (app panel toggle), `right_panel_shortcuts` (shortcut editor)

#### `app/src/main/AndroidManifest.xml`
- `SplitPreviewActivity` → `exported="true"` (needed for ADB launch during testing)
- Added `FOREGROUND_SERVICE_MEDIA_PROJECTION` permission (for legacy MediaProjection flow, kept for now)
- Added `mediaProjection` to `UsbLinkForegroundService` foreground service types
- Registered `RightPanelShortcutsActivity`

#### `app/.../mirror/SecondaryDisplayView.kt`
- `launchApp`: replaced `ActivityOptions.makeBasicActivity()` (API 33+) with `ActivityOptions.makeCustomAnimation(context, 0, 0)` for API 29+ compat

#### `app/src/test/.../video/SplitLayoutTest.kt`
- Clamp tests updated to `[0.1, 0.9]` bounds
- `applyDrag` extreme tests: now expect `0.0f` / `1.0f` (not `0.2f` / `0.8f`)
- Added `isCollapsing` unit tests (below/above/at threshold)
- Added "drag into collapse zone" integration test

---

### Architecture Decisions

**Why not MediaProjection mirror?**
`VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR` copies the phone's primary display — the driver would see the phone home screen, not independent content. We use `FLAG_PUBLIC | FLAG_OWN_CONTENT_ONLY` to create a truly independent screen. The right panel is a third independent display: phone screen, AA left panel, app panel right panel all run simultaneously.

**Touch forwarding**
The secondary VirtualDisplay has no physical input device. Touches received by the right half of the car's touchscreen arrive in `SecondaryDisplayView.setOnTouchListener`. They are scaled from TextureView coordinates to Presentation coordinates and dispatched via `presentation.window.decorView.dispatchTouchEvent(scaled)`. This works for all views inside `RightPanelPresentation`. Native apps launched via `setLaunchDisplayId` require the user to interact from the phone screen (input routing to non-owned windows requires system permission).

**App launch compatibility**
Apps with `resizeableActivity=false` ignore `setLaunchDisplayId` and fall back to the phone's primary display. Standard Google apps (Maps, YouTube, Chrome) all support multi-window. The hint text in `RightPanelShortcutsActivity` informs the user of this limitation.

---

### Known Limitations / Future Work

- Touch for native apps launched on the secondary display requires phone interaction (system permission needed to route input to non-owned windows)
- `PhoneMirrorView` / `MediaProjectionHolder` are dead code — can be removed once the MediaProjection consent flow is cleaned out of `MainActivity` and `UsbLinkForegroundService`
- Right panel shortcut list has no reorder support (drag-to-reorder not yet implemented)
- `RightPanelPresentation` does not persist edit mode across reconnects (always starts in normal mode — intentional)
- Secondary display DPI uses the same auto formula as the primary display (`min(w,h)/720*213`) — no separate DPI setting yet
