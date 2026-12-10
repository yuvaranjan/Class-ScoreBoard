# Architecture & Technical Notes

This document describes the internal architecture of **ClassScoreBoard** (`:mobile` Android app, `web/` Next.js PWA, and `supabase/` backend) for **Android 13 smart boards**, **Android 14–16 phones**, and **web browsers**.

---

## 1. Why Native XML Views in `WindowManager`

While the launcher (`MainActivity`) uses Jetpack Compose + Material 3, the floating overlay (`ScoreOverlayService`) intentionally inflates a single native XML layout (`res/layout/overlay_scoreboard.xml`) directly into `WindowManager`.

- **Zero lifecycle boilerplate:** Compose inside `WindowManager` requires wiring custom `LifecycleOwner`, `ViewModelStoreOwner`, `SavedStateRegistryOwner`, and `Recomposer` loops.
- **Minimal memory & fast startup:** Native `FrameLayout` + `LinearLayout` + `TextView` views attach in milliseconds and use negligible RAM during multi-hour lectures.
- **Single root view:** `overlay_scoreboard.xml` holds `subjectPillBar`, `dragModeBanner`, `pillContainer`, `menuContainer`, and `collapsedDot` in one `FrameLayout`. Switching states only toggles `View.VISIBLE` / `View.GONE` without adding/removing `WindowManager` views.

---

## 2. `WindowManager.LayoutParams` & Draggable Positioning

```kotlin
WindowManager.LayoutParams(
    WRAP_CONTENT,
    WRAP_CONTENT,
    TYPE_APPLICATION_OVERLAY,
    FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or FLAG_WATCH_OUTSIDE_TOUCH,
    PixelFormat.TRANSLUCENT
).apply {
    gravity = Gravity.TOP or Gravity.START
    x = startX
    y = startY
}
```

- **`FLAG_NOT_FOCUSABLE`:** Ensures the overlay never steals input focus from Chrome, PDF readers, or whiteboard apps, and never blocks the soft keyboard.
- **`FLAG_LAYOUT_IN_SCREEN`:** Places the overlay consistently relative to screen edges across devices.
- **`FLAG_WATCH_OUTSIDE_TOUCH`:** Delivers `MotionEvent.ACTION_OUTSIDE` to `overlayRoot` so tapping anywhere outside the expanded Action Menu (or Drag Mode) returns cleanly to `ACTIVE_PILL`.
- **Normalized Drag Persistence:** Dragging updates `(x, y)` clamped to screen bounds and saves normalized `posXPercent` and `posYPercent` (`0f..1f`) in `ScoreStore`, surviving orientation or resolution changes. When opening `ACTION_MENU`, `arrangeMenuPosition()` stacks `menuContainer` above the pill if `y > screenHeight / 2`, or below otherwise.
- **Directly Draggable Minimized Dot:** In `COLLAPSED_DOT` state (triggered via **Minimize** in the Action Menu), `collapsedDot` handles `ACTION_DOWN` / `ACTION_MOVE` / `ACTION_UP` directly with `scaledTouchSlop` and `getLongPressTimeout()`, allowing free dragging while preserving single-tap restore and long-press Action Menu access. Restoring from the dot calls `clampExpandedPosition()` so the full `280dp` pill stays inside screen bounds.

---

## 3. Foreground Service & Android 13–16 Compatibility

- `mobile/build.gradle.kts` targets `compileSdk = 37.1`, `targetSdk = 36`, and `minSdk = 33`.
- Because `targetSdk >= 34`, Android 14+ enforces foreground service types:
  - `AndroidManifest.xml` declares `FOREGROUND_SERVICE_SPECIAL_USE`, `android:foregroundServiceType="specialUse"`, and `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE`.
  - `ScoreOverlayService.startAsForeground()` calls the 3-argument `startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` on API 34+ and falls back to the 2-argument `startForeground(id, notification)` on API 33.
- `POST_NOTIFICATIONS` is requested in `MainActivity` so the persistent low-importance notification remains visible and includes a **Stop** action.
- `android:usesCleartextTraffic="true"` is enabled in `AndroidManifest.xml` so optional college captive portal HTTP requests (`http://<serverIp>:2280`, `:2281`) and `http://connectivitycheck.gstatic.com/generate_204` work on Android 13+.

---

## 4. State Persistence (`ScoreStore`)

`ScoreStore` wraps `SharedPreferences("class_scoreboard_prefs", MODE_PRIVATE)` and persists:

| Key | Type | Default | Notes |
| --- | --- | --- | --- |
| `join_code` | `String?` | `null` | 6-char paired classroom join code |
| `classroom_id` | `String?` | `null` | Paired classroom UUID |
| `classroom_name` | `String` | `"Offline Classroom"` | Paired classroom display name |
| `team_a_name` | `String` | `"TEAM A"` | Blank input falls back to default |
| `team_b_name` | `String` | `"TEAM B"` | Blank input falls back to default |
| `active_subject_id` | `String` | `"local-general"` | Currently selected subject UUID |
| `subjects_json` | `String` | `[General 0-0]` | JSON array of `SubjectScore` items |
| `pending_actions_json` | `String` | `[]` | Offline delta/reset/subject queue |
| `pos_x_percent` | `Float` | `0.95f` | Normalized horizontal position (`0f..1f`) |
| `pos_y_percent` | `Float` | `0.04f` | Normalized vertical position (`0f..1f`) |
| `is_collapsed` | `Boolean` | `false` | Restores dot state if service restarts |
| `college_wifi_auto_login` | `Boolean` | `false` | Per-device toggle for college Wi-Fi check/auto-login & overlay menu button |
| `college_wifi_username` | `String` | `"25am040"` | College captive portal username |
| `college_wifi_password` | `String` | `"123456"` | College captive portal password |
| `college_wifi_server_ip` | `String` | `"172.100.64.1"` | College captive portal server IP |

---

## 5. Supabase Fast-Sync Architecture (v2.0)

To achieve sub-100ms syncing across smartboards, phone companions, and web dashboards without race conditions:

1. **0ms Optimistic UI:** Tapping `+1`, `-1`, `Reset`, or switching subjects updates local state and UI immediately.
2. **Non-Clobbering Realtime Broadcast (`realtime:classroom:<classroom_id>`):** Both Android (`SupabaseSyncClient` over OkHttp WebSocket) and `web/` (`supabase-js` channel) broadcast lightweight `score_update` (carrying `team` + `delta` or `reset: true` so two simultaneous operators never overwrite each other) and `subject_change` frames directly over WebSockets.
3. **Atomic Delta RPCs (`SECURITY DEFINER`):** Instead of sending absolute score overwrites, clients call `adjust_score(p_join_code, p_subject_id, p_team, p_delta, p_source)`, `reset_subject_scores(...)`, and `set_active_subject(...)`. Concurrent taps from smartboard + multiple phones never overwrite each other.
4. **Admin-Only RLS + Join-Code Gating:** Direct table access (`classrooms`, `subjects`, `score_events`) is restricted to authenticated users present in `public.admins` (`is_admin()`). Devices never receive direct table access and authenticate actions via `join_code` inside `SECURITY DEFINER` RPCs.
5. **Coalesced Offline-First Outbox & Fallback Sync:** On `/remote`, taps enter a single-flight `localStorage` outbox (`coalesceQueue` merges consecutive same-team `ADJUST` deltas with a 350ms debounce while locking any in-flight item via `inFlightIdRef`, paired with a 7.5s `AbortController` fetch timeout, 3s–15s retry backoff, `visibilitychange` wake-up flush, HTTP Broadcast fallback via `/realtime/v1/api/broadcast`, and post-flush `get_classroom_state` reconcile). On Android, `ScoreOverlayService` flushes `ScoreStore.pendingActions` on reconnect and runs a 15-second fallback reconcile when no recent broadcast has arrived.

---

## 6. Web Dashboard & Low-Bandwidth PWA (`web/`)

- **Next.js App Router + Tailwind CSS** deployed on Vercel (`Root Directory = web`):
  - `/remote`: Installable PWA (`public/manifest.json` + `public/sw.js` `classscoreboard-v2.3-shell` stale-while-revalidate navigation with 2s timeout fallback) with swipeable subject switcher, large `+1` tap zones, `-1`, two-tap `Reset`, `Queued (N)` badge, and `?code=` pairing.
  - `/admin`: Supabase Auth admin console to create classrooms, rotate Join Codes, and add/remove subjects.
  - `/classroom/[id]`: Live classroom scoreboard and per-subject table.

---

## 7. GitHub Releases Auto-Updater (v2.1)

- `GitHubUpdateChecker` queries `https://api.github.com/repos/yuvaranjan/Class-ScoreBoard/releases/latest` on launch, ignores drafts/prereleases, compares numeric semver segments against `BuildConfig.VERSION_NAME`, and finds the `.apk` release asset.
- `ApkUpdater` streams the APK to `cacheDir/updates/ClassScoreBoard-update.apk` with progress reporting, verifies `packageManager.canRequestPackageInstalls()` (`REQUEST_INSTALL_PACKAGES`), and launches Android's package installer via `FileProvider` (`${applicationId}.fileprovider`, `res/xml/file_paths.xml`).

---

## 8. College Wi-Fi Connectivity Check & Portal Auto-Login (`:mobile` Only)

- **Opt-In Per Device:** `ScoreStore.collegeWifiAutoLoginEnabled` defaults to `false`. When disabled, `ScoreOverlayService` connects directly to Supabase and hides `btnWifiReconnect` in `overlay_scoreboard.xml`.
- **Startup Probe (`CollegeWifiClient.hasInternetAccess`):** When enabled, `ScoreOverlayService` opens the overlay immediately and checks `NetworkCapabilities` (`NET_CAPABILITY_INTERNET`, not `NET_CAPABILITY_CAPTIVE_PORTAL`, `NET_CAPABILITY_VALIDATED`) followed by an HTTP `204` probe to `http://connectivitycheck.gstatic.com/generate_204` so silently expired portal sessions are detected.
- **Wi-Fi-Bound Portal Login (`AndroidWifiConnectionFactory` + `CollegeWifiClient`):** If offline, `AndroidWifiConnectionFactory` binds `HttpURLConnection` directly to the Wi-Fi `Network` (falling back to a `NetworkRequest` for `TRANSPORT_WIFI` without `NET_CAPABILITY_INTERNET`). `CollegeWifiClient.login` posts credentials with Desktop Chrome headers and a per-run cookie jar to `http://<serverIp>:2280/submit/user_login.php`, clears stale sessions via `del_old_user_session.php` on concurrent-login errors, and verifies `:2281/submit/status_popup.php`.
- **Reconnect & Reconcile:** On login success (both on startup and via the Action Menu `Reconnect Wi-Fi` button), `ScoreOverlayService` calls `SupabaseSyncClient.connectRealtime(classroomId, forceReconnect = true)` and flushes `ScoreStore.pendingActions` via `reconcileWithServer()`.
