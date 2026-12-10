# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [2.4.0] - 2026-12-10

### Added
- **Optional College Wi-Fi Auto-Login & Reconnect (`:mobile` Android only)**:
  - Added a per-device **College Wi-Fi Auto-Login** toggle (`OFF` by default) in `MainActivity` backed by `ScoreStore`, plus a **Portal Settings** dialog defaulting to `25am040` / `123456` / `172.100.64.1` (`CollegeWifiConfig`).
  - Added `CollegeWifiClient` and `AndroidWifiConnectionFactory` (ported from `WifiLogin`) to probe real internet access (`connectivitycheck.gstatic.com/generate_204`) on overlay startup when enabled, automatically log into the college captive portal (including stale-session cleanup) if offline, and reconnect/reconcile Supabase sync in the background.
  - Added a **Reconnect Wi-Fi** button in the long-press Action Menu (`overlay_scoreboard.xml`, visible only when College Wi-Fi Auto-Login is enabled) to manually trigger portal login and force-reconnect Supabase sync.

### Release
- Bumped `:mobile` to `versionCode = 6`, `versionName = "2.4"` and published signed APK at `releases/ClassScoreBoard-v2.4.apk`.

## [2.3.0] - 2026-12-03

### Added
- **Custom App Icon & Web Favicon**:
  - Designed a custom split blue/red scoreboard Android adaptive launcher icon (`ic_launcher_background.xml`, `ic_launcher_foreground.xml`) with live sync dot and `A` / `B` badges.
  - Added matching Web favicon and PWA icon (`web/src/app/icon.svg`, `web/public/icon.svg`, `web/src/app/layout.tsx`) and bumped service worker cache to `classscoreboard-v2.3-shell`.

### Fixed
- **Fast-Tap Off-by-One Sync Race (`web/src/app/remote/page.tsx`)**:
  - Updated `persistSnapshot` to synchronize `snapshotRef.current` immediately before React state updates so rapid taps never read stale scores.
  - Locked the in-flight outbox item (`inFlightIdRef`) against `coalesceQueue` merging while its RPC is in flight, and added an authoritative `get_classroom_state` reconcile after the outbox drains.

### Release
- Bumped `:mobile` to `versionCode = 5`, `versionName = "2.3"` and published signed APK at `releases/ClassScoreBoard-v2.3.apk`.

## [2.2.0] - 2026-12-03

### Added
- **Ultra-Low-Bandwidth PWA & Two-Operator Sync Hardening (`web/public/sw.js`, `web/src/app/remote/page.tsx`, `web/src/lib/supabase.ts`)**:
  - Stale-while-revalidate navigation for `/remote` (`classscoreboard-v2.2-shell`) with a 2s network fallback timeout for instant cold launches on 1-bar 4G.
  - Single-flight coalesced outbox queue (`coalesceQueue`) with 350ms tap batching, 7.5s `AbortController` fetch timeout, exponential retry backoff (3s–15s), `visibilitychange`/`pageshow` wake-up flush, and a `Queued (N)` header badge.
  - Non-clobbering delta broadcasts (`team` + `delta`) so two simultaneous operators (Team A and Team B) never overwrite each other, plus HTTP Broadcast fallback (`sendHttpBroadcast`) when flushing while the WebSocket is disconnected.
- **Smartboard Fallback Reconcile (`ScoreOverlayService`, `SupabaseSyncClient`)**:
  - Added non-clobbering `team`/`delta`/`reset` handling for `RemoteEvent.ScoreUpdate` and a lightweight 15s fallback reconcile loop when no recent broadcast has arrived.

### Changed
- **Android Overlay Minimize & Draggable Dot (`ScoreOverlayService`, `overlay_scoreboard.xml`)**:
  - Renamed the Action Menu `Dot ●` button to `Minimize`.
  - Made the minimized translucent floating dot directly draggable on touch (saving normalized coordinates) while preserving single-tap restore (with safe screen-edge clamping) and long-press Action Menu access.
- **Release**:
  - Bumped `:mobile` to `versionCode = 4`, `versionName = "2.2"` and published signed APK at `releases/ClassScoreBoard-v2.2.apk`.

## [2.1.0] - 2026-12-03

### Added
- **GitHub Releases Auto-Update (`GitHubUpdateChecker`, `ApkUpdater`)**:
  - Silently checks `https://api.github.com/repos/yuvaranjan/Class-ScoreBoard/releases/latest` on app launch using OkHttp and compares semver tags against `BuildConfig.VERSION_NAME`.
  - Streams `.apk` assets into `cacheDir/updates/` with live progress feedback and launches Android's package installer via `FileProvider` (`res/xml/file_paths.xml`) and `REQUEST_INSTALL_PACKAGES`.
  - Added an **Update Available** card with release notes, progress bar, **Download & Install** button, and a **Check for Updates** footer in `MainActivity`.
  - Added unit tests in `GitHubUpdateCheckerTest` for semver tag comparison.
- **Release**:
  - Bumped `:mobile` to `versionCode = 3`, `versionName = "2.1"` and published signed APK at `releases/ClassScoreBoard-v2.1.apk`.

## [2.0.0] - 2026-12-03

### Added
- **Supabase Backend (`supabase/migrations/001_v2_schema.sql`, `supabase/SETUP.md`)**:
  - Postgres schema (`admins`, `classrooms`, `subjects`, `score_events`) with strict RLS (admin-only direct table access) and join-code-gated `SECURITY DEFINER` RPCs (`pair_classroom`, `get_classroom_state`, `adjust_score`, `reset_subject_scores`, `set_active_subject`, `admin_create_classroom`, `admin_rotate_join_code`).
- **Fast Cloud Sync & Offline Queue (`SupabaseSyncClient`, `Models.kt`)**:
  - OkHttp-based PostgREST RPC + Phoenix Realtime Broadcast WebSocket client (`realtime:classroom:<id>`) for sub-100ms sync across smartboards, phone companions, and web dashboards, plus automatic offline delta queue flushing on reconnect.
- **Multi-Subject Support & Swipeable Action Menu**:
  - Added a compact subject + sync status indicator bar (`subjectPillBar`) above the floating pill and a swipeable subject strip (`◀` / `▶` or horizontal swipe) inside the long-press Action Menu (`overlay_scoreboard.xml`).
- **Join Code Pairing (`MainActivity`)**:
  - Added 6-character Join Code pairing, live sync status indicator, and subject selection chips with offline mode fallback.
- **Next.js Web Dashboard & Installable PWA Companion (`web/`)**:
  - **Phone Companion PWA (`/remote`)**: Installable offline-ready PWA (`manifest.json`, `sw.js`, `localStorage` queue) optimized for low-bandwidth Wi-Fi, with `?code=` QR/link pairing, swipeable subject switcher, `+1`/`-1`, and two-tap `Reset`.
  - **Admin Dashboard (`/admin`)**: Supabase Auth login gated by `public.admins`, classroom creation, Join Code management (copy/rotate/remote link), and subject management.
  - **Live Classroom View (`/classroom/[id]`)**: Real-time scoreboard and per-subject table.
  - Added `web/start.bat` for one-click local testing.
- **Release**:
  - Bumped `:mobile` to `versionCode = 2`, `versionName = "2.0"` and built signed APK at `releases/ClassScoreBoard-v2.0.apk`.

### Changed
- **Draggable Move Mode (`ScoreOverlayService`, `ScoreStore`)**:
  - Replaced fixed 4-corner rotation with free dragging (`Gravity.TOP | Gravity.START`) saved as normalized screen percentages (`posXPercent`, `posYPercent`). Tapping **Move** enters `DRAG_MODE` (`bg_pill_drag_mode.xml`), and the Action Menu automatically opens above the pill when positioned in the bottom half of the screen.

## [1.0.0] - 2026-12-03

### Added
- **Floating Scoreboard Overlay (`ScoreOverlayService`)** rendered via `WindowManager` and native XML views (`overlay_scoreboard.xml`):
  - **Active Split Pill (`280dp × 76dp`)**: High-contrast Team A (`#1E40AF`) and Team B (`#B91C1C`) halves with `32sp` tabular scores, `12sp` labels, scale-pop animation, and `+1` flash indicator.
  - **IR Touch Debounce**: `250ms` cooldown on `+1` taps to prevent double-counting on interactive smart board touch panels.
  - **Action Menu Drawer**: Long-press toggle exposing `-1 A`, `-1 B`, `Dot ●`, `Reset` (with 2-tap `"Confirm?"` safety timeout), `Move` (4-corner cycle with automatic menu-above/below reordering), and `Close`.
  - **Outside-Tap Dismissal**: Automatically closes the Action Menu when tapping outside the overlay.
  - **Collapsed Translucent Dot (`48dp × 48dp`, 35% opacity)**: Split blue/red ring with single-tap restore and long-press menu access.
  - **Foreground Service & Notification**: Persistent low-priority notification with a quick `Stop` action and Android 14+ `specialUse` foreground service type support.
- **Launcher & Setup Screen (`MainActivity`)**:
  - Runtime checks and launchers for `SYSTEM_ALERT_WINDOW` and `POST_NOTIFICATIONS`.
  - Team A / Team B name inputs, 4-corner default selector, saved score preview with reset, and `Start Scoreboard` (auto-finishes activity) / `Stop Scoreboard` controls.
- **Persistent State (`ScoreStore`)**:
  - `SharedPreferences` storage for scores, team names, selected corner, and collapsed state.
- **Release & Docs**:
  - Signed sideload-ready APK at `releases/ClassScoreBoard-v1.0.apk`.
  - Added `README.md`, `docs/ARCHITECTURE.md`, and `CHANGELOG.md`.
