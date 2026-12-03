# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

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
