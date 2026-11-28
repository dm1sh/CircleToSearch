# Changelog

All notable changes to this fork, newest first. The fork starts from
[Art-ovv/CircleToSearch](https://github.com/Art-ovv/CircleToSearch) at
`cf81962` (2026-10-01), which itself descends from
[AKS-Labs/CircleToSearch](https://github.com/AKS-Labs/CircleToSearch) v0.5.
Changes made in Art-ovv's fork before that point are documented in the README section
"Changes since upstream v0.5" and are not repeated here.

## v1.2.2 - 2026-11-28

`versionCode` 10202000, `versionName` 1.2.2. Codes are now derived from the version name -
`major*10000 + minor*100 + patch`, times 1000 - and the ABI split appends `2` (arm64-v8a) or
`1` (armeabi-v7a). Debug builds are signed with the release key and use the same base plus
their CI run number, so a new build installs over the previous one and a release installs over
the debug builds of the version it replaces. The workflow run counter restarted at 1 with this
fork (the v1.2.2 build was release run #5, i.e. `versionCode` 5), and the older v1.2.0/v1.2.1
APKs carry codes 3-5, so every device updates onto this release.

Image search now uploads the picture on the device side of the WebView and shares its cookie
session, so Google shows the selection on the first page load and AI mode accepts it. The
results browser lost its half-open state, the engine chips are centred and evenly spaced, the
top bar is back to its pre-fork look, and the app no longer nags on launch when it is already
the default assistant. Debug builds are signed with the release key and published per ABI.

### Fixed

- **The results browser had a half-open state.** It now has two: closed or fully open, with
  no swipe handling at all. System Back closes it in one press (after stepping back through
  the page history), and the close button in the header still works.
- **Search engine tabs were off-centre with wide gaps.** They used `ScrollableTabRow`, which
  gives every tab the same large minimum width and scrolls horizontally, so the pills sat
  right-shifted with dead space between them. The row is now a centred `Row` of pills sized
  to their own labels. One padding value is used for the chip inner padding, the gap between
  chips and the row's top/bottom margin, so the row is symmetric.
- **"Double tap status bar" toast on every launch.** The app is usually opened as the default
  assistant or through its icon, so the reminder was noise; it is gone.
- **Accessibility prompt when the app is the default assistant.** As the assistant it already
  gets the screen, so the red "Enable Accessibility" card no longer appears; the section is
  reduced to an optional note about the status-bar double tap.
- Camera mode and the camera card described Litterbox/Catbox, which are no longer used. They
  now describe what actually happens: engines receive the photo directly, and only the
  URL-based ones fall back to a host.
- **Google results showed a broken image and AI mode said "the uploaded file expired".** The
  upload used its own HTTP session, so the WebView that opened the results page had no
  cookie tying it to the uploaded picture. Google answers the Lens upload with
  `Set-Cookie: NID=…` and checks the `vsrid` against it. The uploader now shares the
  WebView's cookie jar in both directions (`SearchCookieStore` / `WebViewCookieStore`): the
  upload sends the cookies the WebView already has, and every `Set-Cookie` from the upload
  response is stored in that jar before the results page loads. The picture is uploaded
  directly, with no third-party host, and is readable from the first page load.
- The close/three-dots bar no longer appears while the results browser is closed, and the
  selection UI (gradient border and action bar) is hidden while the browser is open, so
  nothing draws a stray edge across that bar's buttons.
- `gradlew` is executable again in the repository.
- **Black screen on the first image search.** The direct upload ran inside the results
  WebView and could not submit a multipart form from a generated page, so the tab sat on
  the local page. Every engine is now uploaded to from the app and the tab loads the real
  results URL (Google Lens `vsrid`, TinEye `query_hash`, Yandex `cbir_id`, Bing via a
  hosted URL). See `docs/image_search.md`.
- Litterbox, the image-host fallback, now answers `500`; uguu.se replaces it.
- The results header (close and dots) stays visible and tappable while the results sheet is
  open, at any height; it is hidden once the sheet is closed.

### Changed

- Settings opens the full settings screen (search method, smart chips, engine order, overlay
  hot zones, browser behaviour, OCR language packs) from both the launcher gear and the
  browser's dots menu, and engine order changes apply to an overlay that is already running.

### Added

- Long press on a link in the results browser offers "Copy link" and "Open in browser".

## v1.2.1 - 2026-11-27

`versionCode` 10, `versionName` 1.2.1. Supersedes v1.2.0, whose APKs were built before the
upload-recovery work below; v1.2.0 also shipped without the `LICENSE` file.

### Image search

- A direct in-WebView upload that silently produces no results is now detected and
  recovered. Bing, in particular, answers a rejected upload with its full results shell
  containing no `insightsToken`, `ccid`, or `murl` data - an empty page that otherwise
  looks like a successful search. Each direct-upload tab probes its landing URL and page
  content in `onPageFinished` and, on failure, is demoted exactly once to a hosted-URL
  search in the same tab (Yandex CDN first, Litterbox second), with a toast if no host is
  reachable.
- Google's bot check at `/sorry/index?continue=...` embeds the intended results URL, so it
  is now excluded before any results-URL pattern is matched.
- `uploadBytes(ByteArray)` retries a failed direct upload with the JPEG that was already
  encoded for the generated page, instead of re-encoding the bitmap.

### Licensing and documentation

- `LICENSE` (GPL-3.0) added to the repository.
- README credits name both AKS-Labs (original application) and Art-ovv (the fork this is
  based on) and say what each contributes, plus the third-party licenses that stay with
  their components.
- `CHANGELOG.md` added, and the README points at it for the changes made specifically in
  this fork.

## v1.2.0 - 2026-11-27

First tagged release of this fork. Signed APKs are published from the tag by
`.github/workflows/release.yml`: `arm64-v8a` and `armeabi-v7a`, plus `SHA256SUMS.txt`.

### Image search

- Google Lens, Bing, and TinEye are now searched by **posting the picture to the
  engine itself** from inside its own WebView (`lens.google.com/v3/upload`,
  `bing.com/images/search?iss=sbiupload`, `tineye.com/search`), so the screenshot never
  passes through a third-party file host.
- Yandex is uploaded through its reverse-image JSON endpoint, which returns a `cbir_id`
  and a public URL on `avatars.mds.yandex.net`; that URL doubles as the hosted fallback
  for engines that only accept a URL.
- A direct upload that silently produces no results (Bing in restricted regions renders
  its results shell with no data) is detected in `onPageFinished` and demoted once to a
  hosted-URL search in the same tab.
- One encode per selection (1280 px, JPEG q88) shared by every transport, and a bounded
  per-selection URL cache so switching tabs never re-uploads.
- Removed the permanent Catbox fallback; the last-resort Litterbox copy expires in one
  hour.
- 20 s timeouts, one retry, and cancellation propagated from a new selection.

### Overlay

- Smart chip display preferences: per-kind visibility (links, email addresses, phone
  numbers, UPI ids, QR codes and barcodes), a 36-64 dp chip size, and optional haptic
  confirmation on tap, all in Settings.

### Build, CI, and packaging

- `namespace` and `applicationId` are exactly `dm1sh.CircleToSearch`, so the app installs
  alongside upstream and Art-ovv builds without sharing data.
- AIDL files live under `app/src/main/aidl/dm1sh/CircleToSearch/ocr/` so
  `compileDebugAidl` accepts them.
- New `Android CI` workflow: static checks, JVM unit tests, and two debug APK artifacts on
  every push.
- New `Release` workflow: tag push builds a **signed** release from the keystore in Actions
  secrets, verifies the signature with `apksigner`, rejects debug-signed output, and
  publishes the APKs with checksums.
- New `scripts/static_checks.py`: AIDL path/package consistency, source layout, balanced
  brackets, leftover identifiers, the application id, the signing contract, missing
  resources, and conflict markers - all in about a second, without Gradle.
- `LICENSE` (GPL-3.0) added; it was missing from the source repository even though the
  project is GPL-3.0.

### Documentation

- `docs/image_search.md` rewritten for the real transports.
- `docs/ocr-model-switching.md` added: why `eslav` and `zh_en` are separate recognisers
  rather than one switchable model, and what automatic script detection would require.
  Explanation only, no behaviour change.
- README updated for the fork identity, build/CI/signing, privacy notes, and credits.

### Tests

- `ImageSearchUploaderTest`: Yandex JSON parsing, generated upload pages, result-URL and
  result-page heuristics, URL templates.
- `SmartChipSettingsTest`: chip settings snapshot logic.
- JVM suite runs in CI on every push.
