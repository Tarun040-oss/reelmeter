# ReelMeter (Android)

A privacy-first Android app that detects when YouTube Shorts or Instagram Reels are open, tracks how many you scrolled today, displays a draggable floating numeric counter overlay anywhere on your screen, and stores a 7-day history locally.

## Build APK
- Open this folder in Android Studio (Ladybug or newer).
- Allow Gradle sync to download Android Gradle Plugin 8.7.3 and Kotlin 2.0.21.
- Select **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
- Install `app/build/outputs/apk/debug/app-debug.apk` on your phone.

### Optional: Build APK via GitHub Actions (no Android Studio needed)
1. Push this folder to a **private** GitHub repository.
2. Open the **Actions** tab and run **Build Debug APK** (runs automatically on push).
3. Download the `ReelMeter-debug-apk` artifact and install the APK on your phone.

## Setup on phone
1. Install the APK.
2. Open ReelMeter and grant **Display over other apps** permission.
3. Enable ReelMeter in **Settings > Accessibility > Installed apps > ReelMeter**.
4. Open YouTube Shorts or Instagram Reels.
5. Drag the floating counter bubble anywhere on screen — your position saves automatically.
6. Tap the bubble to see today's Shorts / Reels breakdown or adjust the count.

## Technical limitations
- There is no official public Instagram or YouTube API that exposes every Reel/Short watched by another app.
- This app uses Android `AccessibilityService` with a conservative in-memory visible-node heuristic and one-way SHA-256 item fingerprinting to count scroll transitions. App UI updates, localization, hidden labels, ads, loading states, and repeated content can cause occasional misses or false counts.
- Android/OEM battery optimization may stop the Accessibility service; exclude ReelMeter from battery restrictions if needed.
- Accessibility access is powerful. This build contains **zero network permissions**, **zero analytics SDKs**, and **never stores screen text**. Inspect the source before installing.

## Privacy
- No `INTERNET` permission — physically incapable of uploading or leaking data.
- `android:allowBackup="false"` and strict `data_extraction_rules.xml` prevent cloud backups.
- Only anonymous daily integer counters and bubble X/Y coordinates are stored in app-private `SharedPreferences`.
- Uninstalling ReelMeter erases all local history immediately.
