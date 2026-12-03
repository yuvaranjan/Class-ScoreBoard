# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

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
