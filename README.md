<div align="center">
  <img src="app/src/main/res/drawable/circletosearch.png" width="160" alt="CircleToSearch icon">
  <h1>CircleToSearch</h1>
  <p>A privacy-conscious Android screen search, OCR, translation, and selection overlay.</p>

  [![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/10)
  [![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
  [![Repository](https://img.shields.io/badge/GitHub-dm1sh%2FCircleToSearch-181717?logo=github)](https://github.com/dm1sh/CircleToSearch)
</div>

## About this fork

This repository is an independently maintained fork of
[AKS-Labs/CircleToSearch](https://github.com/AKS-Labs/CircleToSearch), based on
[Art-ovv/CircleToSearch](https://github.com/Art-ovv/CircleToSearch). The comparison
baseline for the changes below is the upstream
[v0.5 release](https://github.com/AKS-Labs/CircleToSearch/releases/tag/v0.5).

The Android application ID is `dm1sh.CircleToSearch`, so it installs side by side with
both upstream and the Art-ovv build and never shares their data or settings.

CircleToSearch captures the current screen after an explicit user gesture and
lets you select text or an image region. Recognition, barcode parsing, and
translation are designed to run on the phone. Network access is used only for
actions that inherently require it, such as a user-requested image or web
search and downloading on-device language models.

## Changes since upstream v0.5

### More reliable system invocation

- Hardened the Android assistant, Accessibility Service, Quick Settings tile,
  screenshot, and overlay hand-off paths against duplicate and stale sessions.
- Added a protected Accessibility-backed fallback for Android builds that keep
  the assistant role but unexpectedly disconnect the Voice Interaction Service.
- Improved process-death, cancellation, timeout, rapid-repeat, and warm-reuse
  handling without silently changing the selected default assistant.
- Reduced conflicts between configurable edge overlays and Android's system
  navigation gestures.

### OCR and text selection

- Replaced Tesseract with bundled, offline PaddleOCR models and corrected the
  geometry of recognition crops so detected words stay aligned with the image.
- Added OCR language-pack management in Settings: download, select, and remove
  recognition models. The bundled East Slavic pack works without a download;
  additional packs are downloaded on request and then run on-device.
- Supports Russian and English text, including small labels, mixed contrast,
  skewed text, and off-centre content.
- Improved reading order, line grouping, AssistStructure/OCR merging, and
  filtering of icon-like false positives while preserving short identifiers,
  serial numbers, prices, and codes.
- Added region-aware text recovery so text inside a drawn or highlighted image
  area can be copied without losing image actions.
- Fixed stale selection state and empty-space interactions that could make text
  impossible to select again.

### QR codes, barcodes, translation, and search

- Added multi-pass recognition for QR, Data Matrix, Aztec, PDF417, MaxiCode,
  Codabar, Code 39/93/128, EAN, UPC, ITF, and RSS formats.
- Detected barcode content can be copied immediately; URLs and supported
  entities expose appropriate actions.
- Added on-device language identification and screen translation using ML Kit
  models downloaded by Android when needed.
- Region selection now keeps Share, Save, text Copy, and image-search actions.
- Image search uploads from the app and opens the engine's real results page: Google Lens
  and TinEye take the picture directly (no third-party host), Yandex returns its own hosted
  copy, and Bing searches that hosted URL. Details in
  [`docs/image_search.md`](docs/image_search.md).

### Camera photo search

- Added a main-screen camera entry point with an in-app CameraX preview. Camera
  permission is requested when needed.
- Taking a photo starts a search of the whole image immediately, without a
  confirmation, selection, or separate web-search tap. The shutter explains
  that this action sends the photo to the selected search engine (or to a
  temporary one-hour file host if that engine needs a URL).
- After the search, the photo remains available in the local selection overlay
  for image-region actions, OCR text copying, translation, QR/barcode scanning,
  sharing, and saving.
- Preserves the entire photo without stretching or cropping by decoding off-thread
  with bounded dimensions, normalizing EXIF orientation via platform `ImageDecoder`,
  and aspect-fitting onto a viewport-proportioned canvas with neutral letterboxing.
- Resilient against activity recreation, process death, cancellation, unavailable
  camera, empty output, repeated taps, and stale work, with stable temporary capture paths,
  completion sidecar markers, and best-effort cleanup of orphaned temporary files
  older than 24 hours (with in-flight captures protected for at least 15 minutes).

### UI, performance, and storage

- Simplified the screen-capture overlay to three compact actions: search the
  whole screen image, translate screen text, and open camera search. Tapping
  empty space still hides the controls without disabling selection.
- Reworked scan feedback, selection trails, control transitions, and result
  overlays with Compose animations that avoid full-screen recomposition.
- Coordinated OCR and barcode jobs, bounded stale work, reused OCR engines, and
  tightened bitmap ownership to reduce latency and memory pressure.
- Bounded transient image caches and added lifecycle cleanup without clearing
  user settings or downloaded OCR models.
- Removed donation prompts and unrelated promotional UI from this fork.
- Added smart chip display preferences: choose which detected kinds (links, email
  addresses, phone numbers, UPI ids, QR codes and barcodes) get a tappable chip, set the
  chip size, and choose whether a chip tap vibrates.
- One settings screen now covers everything (search method, chips, engine order, overlay
  hot zones, browser behaviour, OCR packs); the results browser keeps close/menu always
  visible and offers copy/open on a long-pressed link.
- Removed the permanent Catbox image host; uploads are temporary or go straight to the
  search engine.

## Build and install from source

Requirements:

- JDK 17
- Android SDK 36
- Android platform tools (`adb`) for command-line installation

```bash
git clone https://github.com/dm1sh/CircleToSearch.git
cd CircleToSearch
./gradlew assembleDebug
```

Every push is built by GitHub Actions (`.github/workflows/ci.yml`): static checks, JVM unit
tests, and two debug APKs published as **separate artifacts** (`debug-apk-arm64-v8a-<sha>`
and `debug-apk-armeabi-v7a-<sha>`), so either one can be downloaded on its own. Debug APKs
are signed with the release key, so a new build installs over the previous one instead of
requiring an uninstall. Tagging a commit
(`git tag v1.2.2 && git push origin v1.2.2`) builds and signs a release APK with the keystore
stored in the repository's Actions secrets (`ANDROID_KEYSTORE_BASE64`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`), so local
keystore files are never needed and never committed.

The build produces two APKs:

- `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk` for Pixel 8 and most
  modern Android phones.
- `app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk` for older 32-bit ARM
  devices.

To install the Pixel 8/64-bit build on a connected phone:

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

The `-r` option updates an installation signed with the same key and preserves
its app data. Android will reject an update signed with a different certificate;
in that case the existing package must be uninstalled first, which also removes
its app data and settings.

After installation, launch CircleToSearch, enable its Accessibility Service,
and select it as Android's **Digital assistant app**. You can then invoke it with
the assistant gesture, the configured overlay gesture, or the Quick Settings
tile.

## Development

Useful local checks:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew lintDebug
```

> [!NOTE]
> Camera photo search features are verified via automated unit tests; physical-device testing has not been performed in this environment.

`scripts/static_checks.py` runs in seconds without Gradle and catches the mistakes that
would otherwise cost a full CI cycle: AIDL files whose path does not match their package,
Kotlin sources outside the package directory, unbalanced braces, leftover references to
the pre-fork application id or a `com.`-prefixed one, a wrong
`applicationId`, missing string or drawable resources, and merge-conflict markers.

Connected instrumentation tests are intentionally separate because they
install test packages on the selected device:

```bash
./gradlew connectedDebugAndroidTest
```

## Privacy notes

- OCR, QR/barcode parsing, language identification, and translation inference
  stay on-device after their required models are available.
- The app does not add analytics, advertising, or background screenshot upload.
- A selected image region leaves the device only after the user explicitly
  requests an external image-search action.
- Whole-screen and camera-photo search send the corresponding image to the
  external search service when the user taps Search or the camera shutter.
- For Google, Bing, and TinEye the image is posted straight to that engine; no
  third-party file host is involved. Yandex sees the image as it performs the search,
  and its copy on `avatars.mds.yandex.net` is reused for other engines only if their own
  upload is unavailable. The last-resort Litterbox copy expires after one hour.

## Credits and license

Android package: `dm1sh.CircleToSearch` (namespace and applicationId), version name
`1.2.2`, version code `10202000` (major*10000 + minor*100 + patch, times 1000). CI adds its
run number inside that thousand for debug builds (run 37 -> `10202037`), so every build
installs over the previous one, while a release of the next version still outranks them. The
arm64-v8a APK then gets a `2` and the armeabi-v7a APK a `1` appended by the ABI split, so the
64-bit build is preferred on devices that can run both.

This application is a derivative of two GPL-3.0 projects and keeps their licensing
terms intact:

- **[AKS-Labs/CircleToSearch](https://github.com/AKS-Labs/CircleToSearch)** - the
  original application: screen capture, selection overlay, OCR pipeline, translation,
  image-search plumbing, and the PaddleOCR integration. Upstream copyright and the
  GPL-3.0 headers are retained in every source file that came from it.
- **[Art-ovv/CircleToSearch](https://github.com/Art-ovv/CircleToSearch)** - the fork this
  repository is based on (tip `cf81962`, 2026-10-01, 71 commits ahead of upstream v0.5).
  Most of what makes this build usable is that fork's work: the system-invocation and
  accessibility hardening, the AssistStructure/OCR text merging and region-aware recovery,
  QR/barcode multi-pass recognition, on-device language identification and screen
  translation, the CameraX photo-search flow, and the Compose overlay/scan-feedback
  rework. Those changes are described in "Changes since upstream v0.5" above and are
  carried here unchanged unless a later section says otherwise.

Changes made specifically in this fork are listed in
[`CHANGELOG.md`](CHANGELOG.md), including the direct-to-engine image uploads, the smart
chip display preferences, the signing/CI setup, and the removal of the permanent Catbox
image host.

Both parents are licensed under the **GNU General Public License v3.0**; the full text is
in [`LICENSE`](LICENSE). This repository is distributed under the same license, with no
additional terms. Individual files keep their original copyright headers
(`Copyright (C) 2025 AKS-Labs`, and Art-ovv's headers where present); files written for
this fork carry `Copyright (C) 2026 dm1sh`.

Bundled third-party components keep their own licenses: PaddleOCR PP-OCRv5 models
(Apache License 2.0, downloaded at runtime or bundled under `assets/`), the `paddleocr`
ONNX inference module, AndroidX/Compose (Apache License 2.0), and ML Kit translation and
language-identification models (Google terms, downloaded by Android on demand).
