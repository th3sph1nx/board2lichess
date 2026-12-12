# Board2Lichess

Lightweight, offline-first native Android app (Kotlin + Jetpack Compose, `minSdk = 30`) that captures an on-screen or shared chessboard from any app (Chess.com, Lichess, Reddit, Instagram, YouTube, PDFs) and opens it directly in Lichess Analysis.

## Download
Grab the latest signed APK from the **Releases** tab (`Board2Lichess-v1.1.apk`), copy it to your Android 11+ phone, and install via Package Installer.

## Features & Architecture
- **Silent Screen Capture ([ScreenCaptureAccessibilityService.kt](app/src/main/java/com/board2lichess/service/ScreenCaptureAccessibilityService.kt)):** Uses Android 11+ `AccessibilityService.takeScreenshot(Display.DEFAULT_DISPLAY, ...)` (`canTakeScreenshot="true"`)—no `MediaProjection` popups.
- **Multiple In-App Triggers:**
  - **Floating Scan Button:** Optional draggable `TYPE_ACCESSIBILITY_OVERLAY` button over any app (no extra "Display over other apps" permission needed).
  - **Share Image ([ShareScanActivity.kt](app/src/main/java/com/board2lichess/ui/ShareScanActivity.kt)):** Tap **Share → Scan to Lichess** on any Reddit, X, browser, or Gallery image to scan the clean source image with zero UI buttons or overlays.
  - **Quick Settings Tile ([BoardScanTileService.kt](app/src/main/java/com/board2lichess/service/BoardScanTileService.kt)):** Swipe down and tap **Scan to Lichess**.
  - **Accessibility Shortcut:** Bind volume keys / system Accessibility button via `flagRequestAccessibilityButton`.
  - **Voice / Deep Link ([shortcuts.xml](app/src/main/res/xml/shortcuts.xml), [ScanTrampolineActivity.kt](app/src/main/java/com/board2lichess/ui/ScanTrampolineActivity.kt)):** `board2lichess://scan` bound to `actions.intent.OPEN_APP_FEATURE`.
- **On-Device CV Pipeline:**
  - **Step A ([BoardLocalizer.kt](app/src/main/java/com/board2lichess/cv/BoardLocalizer.kt)):** Full-RGB Sobel edge-density 8×8 grid detection + theme color-axis parity projection (handles isoluminant themes like Gray/Orange and resists Instagram/video overlays and dark scrims), coarse-to-fine corner refinement, and `Matrix.setPolyToPoly` 4-point perspective warp (`512x512`).
  - **Step B ([TflitePieceClassifier.kt](app/src/main/java/com/board2lichess/cv/TflitePieceClassifier.kt)):** Batched `[64, 64, 64, 3]` `UINT8` INT8 spatial CNN ([chess_piece_classifier.tflite](app/src/main/assets/chess_piece_classifier.tflite), 306 KB) trained across 22 open-source Lichess SVG sets, 3 procedural Chess.com-style sets, full-spectrum randomized board colors, 2.6× empty oversampling, dark scrims, and translucent UI overlay augmentations.
  - **Step C ([FenAssembler.kt](app/src/main/java/com/board2lichess/cv/FenAssembler.kt)):** Auto-detects board perspective (`Auto`, `White Bottom`, `Black Bottom`), enforces chess-validity probability constraints (1 King per side, no rank 1/8 pawns), and builds the FEN.
- **Turn-to-Move Prompt & Lichess Export ([TurnPromptActivity.kt](app/src/main/java/com/board2lichess/ui/TurnPromptActivity.kt), [LichessExporter.kt](app/src/main/java/com/board2lichess/export/LichessExporter.kt)):** Displays the cropped board preview, **Flip 180°**, and **♔ White** / **♚ Black** turn buttons, then copies the FEN and launches `https://lichess.org/analysis/standard/<URL_ENCODED_FEN>`.

## Building & Retraining
```bash
# Build debug APK and run unit tests
./gradlew assembleDebug testDebugUnitTest

# Build signed release APK (provide your own keystore)
./gradlew assembleRelease

# Optional: regenerate synthetic dataset and retrain INT8 TFLite model
python3 ml/generate_dataset.py --out ml/dataset
python3 ml/train_chess_cnn.py --data ml/dataset --out app/src/main/assets/chess_piece_classifier.tflite
```
