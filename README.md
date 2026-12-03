# ClassScoreBoard

A lightweight, offline-first floating scoreboard overlay for **Android 13+ interactive classroom smart boards** (tested on 75-inch 4K panels) and Android phones. Designed to stay visible on top of whiteboards, slides, PDFs, or browsers without stealing focus or blocking the on-screen keyboard.

---

## Features (v1.0.0)

- **Always-on-top Floating Overlay (`WindowManager` + native XML views)**
  - **State A — Active Split Pill (`280dp × 76dp`)**: High-contrast Deep Blue (`#1E40AF`) vs Crimson (`#B91C1C`) halves with `32sp` tabular scores, `12sp` uppercase team labels, scale-pop animation, and `+1` flash feedback.
  - **State B — Action Menu Drawer**: Long-press the pill (`~500ms`) to expand `-1 A`, `-1 B`, `Dot ●`, `Reset`, `Move`, and `Close` directly below (or above when anchored to a bottom corner).
  - **State C — Collapsed Translucent Dot (`48dp × 48dp`, 35% opacity)**: Tucks away into the active corner with a split blue/red ring so it doesn't distract from lessons.
- **Smart Board Guardrails**
  - `250ms` tap debounce to prevent stray `+2` double-taps on 40-point IR touch panels.
  - `FLAG_NOT_FOCUSABLE` keeps touches outside the pill passing straight through to Chrome, Newline Whiteboard, or slides, and never blocks the soft keyboard.
  - Two-tap `Reset` confirmation (`Reset` → `Confirm?` with a 3-second auto-disarm) to prevent accidental score wipes.
  - Persistent `SharedPreferences` storage (`ScoreStore`) survives sleep or service restarts.
  - Corner cycling (`Top-Right → Top-Left → Bottom-Left → Bottom-Right`) without drag gestures.

---

## Gesture & Interaction Matrix

| Current State | Gesture | Action |
| --- | --- | --- |
| **Active Pill** | Single tap Left half | Team A `+1` (`250ms` debounce) |
| **Active Pill** | Single tap Right half | Team B `+1` (`250ms` debounce) |
| **Active Pill** | Long press (either half) | Toggles **Action Menu** open/closed |
| **Action Menu** | Tap `-1 A` / `-1 B` | Subtracts 1 from respective team (floor `0`) |
| **Action Menu** | Tap `Dot ●` | Collapses widget to **Translucent Dot** |
| **Action Menu** | Tap `Reset` (twice) | Arms confirmation (`Confirm?`), second tap resets both scores to `0` |
| **Action Menu** | Tap `Move` | Cycles anchor between all 4 screen corners |
| **Action Menu** | Tap `Close` | Stops the overlay foreground service |
| **Action Menu** | Tap outside menu or tap pill | Closes menu back to **Active Pill** |
| **Translucent Dot** | Single tap | Restores **Active Pill** |
| **Translucent Dot** | Long press | Opens **Action Menu** directly |

---

## Sideloading & Installation

Pre-built signed APKs are stored in [`releases/`](releases/).

### Option 1: USB Drive (Smart Board)
1. Copy `releases/ClassScoreBoard-v1.0.apk` to a USB flash drive.
2. Plug the USB drive into the smart board, open its File Manager, and tap the APK to install (allow **Install unknown apps** if prompted).
3. Open **ClassScoreBoard**, grant **Display over other apps** and **Notifications**, enter team names, and tap **Start Scoreboard**.

### Option 2: ADB (Phone or Smart Board)
```powershell
adb install -r releases/ClassScoreBoard-v1.0.apk
```

---

## Building from Source

Requires Android Studio / Android SDK (Compile SDK 37.1, Min SDK 33 / Android 13) and JDK 11+ (e.g. Android Studio's bundled JBR).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :mobile:assembleRelease
```

The signed release APK is output to `mobile/build/outputs/apk/release/mobile-release.apk`.

---

## Project Structure

```text
ClassScoreBoard/
├── mobile/                                      # Primary Android 13+ app (phones & smart boards)
│   └── src/main/
│       ├── AndroidManifest.xml                  # Overlay, FGS specialUse, and notification permissions
│       ├── java/com/yuvaranjan/classscoreboard/
│       │   ├── MainActivity.kt                  # Compose launcher & permission setup
│       │   ├── ScoreOverlayService.kt           # WindowManager foreground service & gestures
│       │   └── ScoreStore.kt                    # SharedPreferences persistence & Corner enum
│       └── res/
│           ├── drawable/                        # Rounded pill, ripples, menu, and collapsed dot
│           └── layout/overlay_scoreboard.xml    # Root FrameLayout for Pill, Menu, and Dot
├── tv/                                          # Default Android TV module (reserved)
├── docs/
│   └── ARCHITECTURE.md                          # Technical architecture & future sync notes
├── releases/
│   └── ClassScoreBoard-v1.0.apk                 # Signed sideload-ready APK
└── CHANGELOG.md                                 # Release history
```

---

## Roadmap

- Companion mobile remote / local Wi-Fi web controller for teachers to update scores from anywhere in the classroom.
- Customizable team accent colors and optional timer/round counter.
