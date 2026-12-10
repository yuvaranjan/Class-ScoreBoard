# ClassScoreBoard

A cloud-synced, offline-first floating scoreboard overlay for **Android 13+ interactive classroom smart boards** (tested on 75-inch 4K panels) and Android phones, paired with an **online Admin Dashboard** and **installable low-bandwidth Web PWA Companion**. Designed to stay visible on top of whiteboards, slides, PDFs, or browsers without stealing focus or blocking the on-screen keyboard.

---

## Features (v2.4.0)

- **Always-on-top Floating Overlay (`WindowManager` + native XML views)**
  - **Active Subject & Sync Bar**: Displays the current subject name and live cloud sync indicator dot (`Green` = Live, `Amber` = Connecting/Syncing, `Red`/`Slate` = Offline) above the pill.
  - **State A — Active Split Pill (`280dp × 76dp`)**: High-contrast Deep Blue (`#1E40AF`) vs Crimson (`#B91C1C`) halves with `32sp` tabular scores, `12sp` uppercase team labels, scale-pop animation, and `+1` flash feedback.
  - **State B — Action Menu Drawer**: Long-press the pill (`~500ms`) to expand a **swipeable Subject Strip** (`◀  SUBJECT (1/N)  ▶`) plus `-1 A`, `-1 B`, `Minimize`, `Reset`, `Move`, `Close`, and an optional `Reconnect Wi-Fi` button (shown when College Wi-Fi Auto-Login is enabled) directly below (or above when positioned in the bottom half of the screen).
  - **State C — Drag Mode**: Tap `Move` to highlight the pill and drag it freely anywhere on screen; release to lock and save normalized coordinates.
  - **State D — Minimized Translucent Dot (`48dp × 48dp`, 35% opacity)**: Tucks away with a split blue/red ring so it doesn't distract from lessons, and can be dragged directly anywhere on screen.
- **Fast Supabase Sync & Multi-Subject Classrooms (v2.0)**
  - **Admin-Only Classroom Creation**: Admins sign into `/admin` to create classroom accounts, configure team names, manage multiple subjects per classroom, and generate/rotate 6-character **Join Codes**.
  - **Sub-100ms Realtime Sync**: 0ms optimistic UI + Supabase Realtime Broadcast WebSockets + atomic Postgres `adjust_score` RPCs prevent concurrent smartboard/phone overwrites.
  - **Offline-First Coalesced Queue**: Score deltas and subject switches queue locally in `SharedPreferences` (Android) or a coalesced `localStorage` outbox (PWA) if Wi-Fi/4G drops, then flush automatically with retry backoff on reconnect.
- **Installable Web PWA Companion & Dashboard (`web/`)**
  - **`/remote`**: Mobile-first installable PWA optimized for ultra-low-bandwidth 1-bar 4G and simultaneous two-operator use, with stale-while-revalidate shell caching, swipeable subject switching, `+1`/`-1`, two-tap `Reset`, `Queued (N)` status badge, and `?code=` URL pairing.
  - **`/admin` & `/classroom/[id]`**: Admin classroom manager and real-time live scoreboard view.
- **GitHub Releases Auto-Update (v2.1)**
  - Silently checks `yuvaranjan/Class-ScoreBoard` Releases on launch and offers one-tap **Download & Install** when a newer APK release is published.
- **Optional College Wi-Fi Auto-Login (`:mobile` Android only)**
  - Per-device toggle (`OFF` by default) in the launcher with configurable portal credentials (defaults: `25am040` @ `172.100.64.1`). When enabled, starting the scoreboard checks internet access in the background, logs into the college captive portal if offline, and exposes a **Reconnect Wi-Fi** button inside the long-press Action Menu.
- **Smart Board Guardrails**
  - `250ms` tap debounce to prevent stray `+2` double-taps on 40-point IR touch panels.
  - `FLAG_NOT_FOCUSABLE` keeps touches outside the pill passing straight through to Chrome, Newline Whiteboard, or slides, and never blocks the soft keyboard.
  - Two-tap `Reset` confirmation (`Reset` → `Confirm?` with a 3-second auto-disarm).

---

## Gesture & Interaction Matrix

| Current State | Gesture | Action |
| --- | --- | --- |
| **Active Pill** | Single tap Left half | Team A `+1` (`250ms` debounce) + cloud sync |
| **Active Pill** | Single tap Right half | Team B `+1` (`250ms` debounce) + cloud sync |
| **Active Pill** | Long press (either half) | Toggles **Action Menu** open/closed |
| **Action Menu** | Swipe left/right on Subject Strip or tap `◀` / `▶` | Switches active subject and syncs to cloud |
| **Action Menu** | Tap `-1 A` / `-1 B` | Subtracts 1 from respective team (floor `0`) |
| **Action Menu** | Tap `Minimize` | Minimizes widget to **Translucent Dot** |
| **Action Menu** | Tap `Reset` (twice) | Arms confirmation (`Confirm?`), second tap resets active subject scores to `0` |
| **Action Menu** | Tap `Move` | Enters **Drag Mode** — drag pill anywhere on screen and release to lock |
| **Action Menu** | Tap `Close` | Stops the overlay foreground service |
| **Action Menu** | Tap `Reconnect Wi-Fi` *(when enabled)* | Re-authenticates with the college Wi-Fi captive portal and reconnects cloud sync |
| **Action Menu** | Tap outside menu or tap pill | Closes menu back to **Active Pill** |
| **Minimized Dot** | Single tap | Restores **Active Pill** (clamped safely on screen) |
| **Minimized Dot** | Drag | Moves the minimized dot anywhere on screen and saves position |
| **Minimized Dot** | Long press | Opens **Action Menu** directly |

---

## Sideloading & Installation

Pre-built signed APKs are stored in [`releases/`](releases/).

### Option 1: USB Drive (Smart Board)
1. Copy `releases/ClassScoreBoard-v2.4.apk` to a USB flash drive.
2. Plug the USB drive into the smart board, open its File Manager, and tap the APK to install (allow **Install unknown apps** if prompted).
3. Open **ClassScoreBoard**, grant **Display over other apps** and **Notifications**, enter your classroom **Join Code** (or use offline mode), and tap **Start Scoreboard**.

### Option 2: ADB (Phone or Smart Board)
```powershell
adb install -r releases/ClassScoreBoard-v2.4.apk
```

---

## Web Dashboard & PWA Companion Setup

1. Follow [`supabase/SETUP.md`](supabase/SETUP.md) to run [`supabase/migrations/001_v2_schema.sql`](supabase/migrations/001_v2_schema.sql) and add your Admin user.
2. **Test locally on Windows:** double-click [`web/start.bat`](web/start.bat) (or run `npm run dev` inside `web/`).
3. **Deploy to Vercel:** import the repo with **Root Directory** set to `web`, **Production Branch** set to your active branch, and configure `NEXT_PUBLIC_SUPABASE_URL` and `NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY`.

---

## Building Android from Source

Requires Android Studio / Android SDK (Compile SDK 37.1, Min SDK 33 / Android 13) and JDK 11+ (e.g. Android Studio's bundled JBR).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :mobile:testDebugUnitTest :mobile:assembleRelease
```

The signed release APK is output to `mobile/build/outputs/apk/release/mobile-release.apk`.

---

## Project Structure

```text
ClassScoreBoard/
├── mobile/                                      # Primary Android 13+ app (phones & smart boards)
│   └── src/main/
│       ├── AndroidManifest.xml                  # Permissions (Overlay, FGS, Internet, Install) & FileProvider
│       ├── java/com/yuvaranjan/classscoreboard/
│       │   ├── MainActivity.kt                  # Compose launcher, Join Code pairing & auto-update UI
│       │   ├── ScoreOverlayService.kt           # WindowManager overlay, drag mode, swipe & sync
│       │   ├── ScoreStore.kt                    # SharedPreferences persistence, subjects & offline queue
│       │   ├── Models.kt                        # SubjectScore, ClassroomSnapshot, PendingAction, SyncStatus
│       │   ├── SupabaseSyncClient.kt            # OkHttp PostgREST RPC + Realtime Broadcast WebSocket
│       │   ├── CollegeWifiClient.kt             # Wi-Fi-bound captive portal login & 204 internet probe
│       │   ├── GitHubUpdateChecker.kt           # GitHub Releases API semver update checker
│       │   └── ApkUpdater.kt                    # In-app APK downloader & FileProvider installer
│       └── res/
│           ├── drawable/                        # Pill, drag-mode border, subject strip, sync dot & dot
│           ├── layout/overlay_scoreboard.xml    # Root FrameLayout for Subject Bar, Pill, Menu & Dot
│           └── xml/file_paths.xml               # FileProvider cache-path for APK updates
├── web/                                         # Next.js App Router dashboard & installable PWA (Vercel)
│   ├── public/                                  # manifest.json, sw.js (offline shell cache), icon.svg
│   ├── src/app/
│   │   ├── page.tsx                             # Landing page (/remote and /admin links)
│   │   ├── remote/page.tsx                      # Installable PWA Phone Companion
│   │   ├── admin/page.tsx                       # Admin Dashboard (classrooms, subjects, join codes)
│   │   └── classroom/[id]/page.tsx              # Live Classroom Board
│   └── start.bat                                # One-click Windows local dev launcher
├── supabase/
│   ├── migrations/001_v2_schema.sql             # Postgres tables, RLS policies, and atomic RPCs
│   └── SETUP.md                                 # Supabase & Vercel setup guide
├── tv/                                          # Default Android TV module (reserved)
├── docs/
│   └── ARCHITECTURE.md                          # Technical architecture & sync design
├── releases/                                    # Signed sideload-ready APKs (v1.0, v2.0, v2.1, v2.2, v2.3, v2.4)
├── GEMINI.md                                    # Workspace rule enforcing documentation updates
└── CHANGELOG.md                                 # Release history
```
