# QuickSnip

QuickSnip is an instant, minimalist Android screen-region snipping tool inspired by desktop shortcuts like `Win + Shift + S`. It freezes your current screen, lets you drag to select any region (or tap once to grab the full screen), copies a lossless PNG straight to Android's system clipboard, and closes silently without saving files to your gallery or cluttering Recents.

## Features

- **Launch from Anywhere**: Trigger QuickSnip over any foreground app using the **Quick Settings tile** (`QuickSnip`) or from the app launcher.
- **Instant Zero-Popup Capture (Android 11+)**: Optional one-time Accessibility Service (`canTakeScreenshot="true"`, `canRetrieveWindowContent="false"`) skips Android's recurring screen-share confirmation dialog.
- **One-Time Popup Fallback (Android 7.0+)**: Falls back to Android's `MediaProjection` API via a short-lived foreground service that captures a single frame and stops immediately.
- **Precision Snipping Overlay**:
  - Edge-to-edge, display-cutout-aware dark scrim with a full-brightness cutout for your selection.
  - Dashed crosshair alignment guides while dragging, corner brackets, and a live monospace pixel-dimension badge (`W × H`).
  - Micro-tap rejection (`< 14dp`) so accidental taps don't copy tiny slivers.
  - One-tap full-screen capture button in the floating top HUD bar (which auto-hides while dragging).
  - Haptic feedback, a brief shutter flash, and a `"Copied to clipboard"` confirmation pill (~450 ms) before exiting silently.
- **Direct to Clipboard, Zero Gallery Clutter**: Compresses the cropped region as a lossless PNG in app-private cache (`cache/snips/`), places its `FileProvider` content URI onto the system clipboard, and automatically prunes older files (keeping at most the 5 most recent snips).

## How to Use

1. **Add the Quick Settings Tile (recommended)**: Swipe down the notification shade, edit your Quick Settings tiles, and drag **QuickSnip** into your active tiles. You can also launch QuickSnip from its app icon.
2. **Choose a Capture Mode (first launch on Android 11+)**:
   - Tap **Enable instant capture** to turn on QuickSnip in Accessibility Settings once and skip the system screen-share popup on future snips.
   - Or tap **Capture once (with popup)** to use Android's standard `MediaProjection` prompt for a single capture.
3. **Snip & Paste**:
   - Drag anywhere across the frozen screen to select a region—releasing your finger copies it to the clipboard immediately.
   - Tap the full-screen icon in the top HUD pill to copy the entire screen, or tap **Close** / press **Back** to cancel.
   - Paste the snipped image directly into any app that accepts clipboard images.

## How It Works & Project Structure

### Capture Flow

1. `MainActivity` (launched directly or via `QuickSnipTileService`) checks if `QuickSnipAccessibilityService` is connected.
2. On Android 11+ with the Accessibility Service enabled, `QuickSnipAccessibilityService.requestScreenshot()` waits briefly for the launcher/Quick Settings shade to settle (80 ms from launcher, 280 ms from tile) and calls `AccessibilityService.takeScreenshot()`.
3. Otherwise, on Android 11+ it presents the setup card (with a one-time fallback button), or on older versions / fallback it requests `MediaProjection` consent and runs `ScreenCaptureService` to grab one frame via `VirtualDisplay` + `ImageReader`.
4. The captured `Bitmap` is handed off in memory through `CaptureRepository` (`StateFlow`) to `SnipViewModel`.
5. `SnipOverlayScreen` displays the frozen frame with the selection canvas. When a region or full screen is committed, `ClipboardHelper.cropAndCopyToClipboard()` crops the bitmap, writes a PNG to `cache/snips/`, prunes old cached snips beyond 5 files, and sets the `FileProvider` URI as the primary clipboard item.
6. After a 450 ms confirmation pill, `SnipViewModel` transitions to `SnipUiState.Finished` and `MainActivity` calls `finishAndRemoveTask()` with zero close transition.

### Key Files

| Component | Purpose |
| :--- | :--- |
| [`MainActivity.kt`](app/src/main/java/com/example/MainActivity.kt) | Translucent edge-to-edge host activity; selects instant vs. `MediaProjection` capture and finishes silently. |
| [`QuickSnipTileService.kt`](app/src/main/java/com/example/tile/QuickSnipTileService.kt) | Quick Settings tile that launches `MainActivity` over any app (`EXTRA_LAUNCHED_FROM_TILE`). |
| [`QuickSnipAccessibilityService.kt`](app/src/main/java/com/example/capture/QuickSnipAccessibilityService.kt) | Least-privilege Accessibility Service for zero-popup `takeScreenshot()` on Android 11+. |
| [`ScreenCaptureService.kt`](app/src/main/java/com/example/capture/ScreenCaptureService.kt) | Short-lived `mediaProjection` foreground service that captures a single frame and stops itself (4 s timeout). |
| [`CaptureRepository.kt`](app/src/main/java/com/example/capture/CaptureRepository.kt) | In-memory `StateFlow<CaptureEvent>` handoff between capture services and `SnipViewModel`. |
| [`ClipboardHelper.kt`](app/src/main/java/com/example/capture/ClipboardHelper.kt) | Crops the selected `Rect`, writes lossless PNG to `cache/snips/`, prunes to 5 files, and sets the clipboard URI. |
| [`SnipViewModel.kt`](app/src/main/java/com/example/ui/SnipViewModel.kt) | Manages `SnipUiState` (`NeedsAccessibilitySetup`, `AwaitingConsent`, `Capturing`, `Selecting`, `Copied`, `PermissionCancelled`, `Finished`). |
| [`SnipOverlayScreen.kt`](app/src/main/java/com/example/ui/SnipOverlayScreen.kt) | Compose UI for the selection canvas, crosshair guides, dimension badge, floating HUD, and setup/error cards. |
| [`ui/theme/`](app/src/main/java/com/example/ui/theme/Theme.kt) | Dark HUD Material 3 color palette (`Color.kt`, `Theme.kt`) and Space Grotesk / JetBrains Mono typography (`Type.kt`). |

## Permissions & Privacy

- **No Internet & No Storage Permissions**: `AndroidManifest.xml` requests neither `INTERNET` nor external media/storage permissions.
- **Accessibility Service (Optional, Android 11+)**: [`accessibility_service_config.xml`](app/src/main/res/xml/accessibility_service_config.xml) sets `android:canRetrieveWindowContent="false"` and `android:canTakeScreenshot="true"`. `onAccessibilityEvent` is intentionally unused—QuickSnip never reads or inspects app content.
- **Foreground Service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`)**: Used solely during the fallback `MediaProjection` single-frame capture and terminated immediately once the frame is acquired.
- **Private Cache & Recents**: Cropped PNGs live only in the app's private `cache/snips/` directory (capped at the 5 most recent files for clipboard pasting), and `MainActivity` sets `android:excludeFromRecents="true"`.

## Requirements & Tech Stack

- **Android**: Android 7.0+ (`minSdk = 24`); Android 11+ (`API 30+`) for zero-popup instant capture; `compileSdk` / `targetSdk = 36`.
- **Stack**: Kotlin, Jetpack Compose + Material 3, Kotlin Coroutines & `StateFlow`, AndroidX `FileProvider`, Gradle (AGP `9.1.1`, Java 11).

## Building from Source

```bash
git clone https://github.com/tama/android-snipping-tool.git
cd android-snipping-tool
```

> **Note:** [`app/build.gradle.kts`](app/build.gradle.kts) configures the `debug` signing config to use `debug.keystore` in the project root (`storePassword = "android"`, `keyAlias = "androiddebugkey"`, `keyPassword = "android"`). Generate one with `keytool` if it is not already present, or adjust `signingConfigs` locally.

Build the debug APK:

```bash
./gradlew assembleDebug
```

Run unit tests:

```bash
./gradlew testDebugUnitTest
```

## License

Licensed under the MIT License — see [LICENSE.md](LICENSE.md) for details.
