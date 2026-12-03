# Architecture & Technical Notes

This document describes the internal architecture of **ClassScoreBoard** (`:mobile` module) and the design decisions made for reliable operation on **Android 13 smart boards** and **Android 14/15/16 phones**.

---

## 1. Why Native XML Views in `WindowManager`

While the launcher (`MainActivity`) uses Jetpack Compose + Material 3, the floating overlay (`ScoreOverlayService`) intentionally inflates a single native XML layout (`res/layout/overlay_scoreboard.xml`) directly into `WindowManager`.

- **Zero lifecycle boilerplate:** Compose inside `WindowManager` requires wiring custom `LifecycleOwner`, `ViewModelStoreOwner`, `SavedStateRegistryOwner`, and `Recomposer` loops.
- **Minimal memory & fast startup:** Native `FrameLayout` + `LinearLayout` + `TextView` views attach in milliseconds and use negligible RAM during multi-hour lectures.
- **Single root view:** `overlay_scoreboard.xml` holds `pillContainer`, `menuContainer`, and `collapsedDot` in one `FrameLayout`. Switching between States A, B, and C only toggles `View.VISIBLE` / `View.GONE` without adding/removing `WindowManager` views. `windowManager.updateViewLayout()` is only called when cycling corners (`Move`).

---

## 2. `WindowManager.LayoutParams` Configuration

```kotlin
WindowManager.LayoutParams(
    WRAP_CONTENT,
    WRAP_CONTENT,
    TYPE_APPLICATION_OVERLAY,
    FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or FLAG_WATCH_OUTSIDE_TOUCH,
    PixelFormat.TRANSLUCENT
)
```

- **`FLAG_NOT_FOCUSABLE`:** Ensures the overlay never steals input focus from Chrome, PDF readers, or whiteboard apps, and never blocks the soft keyboard.
- **`FLAG_LAYOUT_IN_SCREEN`:** Places the overlay consistently relative to screen edges across devices.
- **`FLAG_WATCH_OUTSIDE_TOUCH`:** Delivers `MotionEvent.ACTION_OUTSIDE` to `overlayRoot` so tapping anywhere outside the expanded Action Menu cleanly collapses it back to State A.

---

## 3. Foreground Service & Android 13–16 Compatibility

- `mobile/build.gradle.kts` targets `compileSdk = 37.1`, `targetSdk = 36`, and `minSdk = 33`.
- Because `targetSdk >= 34`, Android 14+ enforces foreground service types:
  - `AndroidManifest.xml` declares `FOREGROUND_SERVICE_SPECIAL_USE`, `android:foregroundServiceType="specialUse"`, and `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE`.
  - `ScoreOverlayService.startAsForeground()` calls the 3-argument `startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` on API 34+ and falls back to the 2-argument `startForeground(id, notification)` on API 33.
- `POST_NOTIFICATIONS` is requested in `MainActivity` so the persistent low-importance notification remains visible and includes a **Stop** action.

---

## 4. State Persistence (`ScoreStore`)

`ScoreStore` wraps `SharedPreferences("class_scoreboard_prefs", MODE_PRIVATE)` and persists:

| Key | Type | Default | Notes |
| --- | --- | --- | --- |
| `score_a` | `Int` | `0` | Clamped to `>= 0` |
| `score_b` | `Int` | `0` | Clamped to `>= 0` |
| `team_a_name` | `String` | `"TEAM A"` | Blank input falls back to default |
| `team_b_name` | `String` | `"TEAM B"` | Blank input falls back to default |
| `corner_index` | `Int` | `0` | `0` Top-Right, `1` Top-Left, `2` Bottom-Left, `3` Bottom-Right |
| `is_collapsed` | `Boolean` | `false` | Restores dot state if service restarts |

---

## 5. Future Extension Points (Companion App / Web App)

To add a companion phone remote or local web controller in v2:
1. Extract score mutations into a shared repository/bus observed by `ScoreOverlayService` (e.g., via `StateFlow` or local broadcast/binder).
2. Host a lightweight local HTTP/WebSocket server (e.g., Ktor CIO or NanoHTTPD) inside a foreground service or bindable component, forwarding `+1`, `-1`, and `Reset` commands into `ScoreStore` and triggering `ScoreOverlayService.syncConfig(context)`.
