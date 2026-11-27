# Image Search Architecture

## Overview

A screenshot is captured, the user draws a region, and the cropped bitmap is sent to
Google Lens, Bing Visual Search, Yandex Images, and TinEye. Results are rendered in
per-engine `WebView` tabs. How the picture reaches each engine depends on what that
engine accepts:

| Engine  | Transport | Where the picture goes |
| ------- | --------- | ---------------------- |
| Google  | multipart `encoded_image` → `https://lens.google.com/v3/upload` | Google only |
| Bing    | multipart `imageBin` + `cbir=sbi` → `https://www.bing.com/images/search?view=detailv2&iss=sbiupload` | Microsoft only |
| TinEye  | multipart `image` → `https://tineye.com/search` | TinEye only |
| Yandex  | multipart `upfile` → `https://yandex.com/images/search?rpt=imageview&format=json` | Yandex CDN |

Google, Bing, and TinEye are uploaded **from inside their own tab**, so the screenshot is
never handed to a third-party file host. Yandex is uploaded from the app because its
reverse-image endpoint answers with JSON (`cbirId`, plus an `originalImageUrl` on
`avatars.mds.yandex.net`) instead of a redirect.

## Direct upload from a WebView

`ImageSearchUploader.directUploadPage()` builds a small self-submitting HTML page:

1. the JPEG is Base64-encoded once and embedded as a string literal;
2. the page decodes it into a `File` via `atob` + `DataTransfer`;
3. the file is attached to a hidden `<input type=file>` in a multipart form;
4. the form posts to the engine's upload endpoint.

The tab loads that page with
`WebView.loadDataWithBaseURL(engineOrigin, html, "text/html", "UTF-8", null)`.
The base URL is the engine's own origin (`https://lens.google.com/`,
`https://www.bing.com/`, `https://tineye.com/`), which makes the injected page
same-site with the engine's cookies and keeps the POST a first-party request. After the
POST the WebView follows the engine's redirect to its normal results page, so history,
back navigation, and pull-to-refresh keep working.

WebView settings stay as before: JavaScript, DOM storage, no file/content access, no
universal access from file URLs, and `MIXED_CONTENT_NEVER_ALLOW`. The generated page is
loaded in memory, so no file permissions are involved.

## Yandex and the hosted-URL fallback

`ImageSearchUploader.yandexUpload()` POSTs the JPEG as `upfile` and parses the JSON
answer:

```json
{"blocks":[{"params":{"cbirId":"859783/v0_…",
 "originalImageUrl":"https://avatars.mds.yandex.net/get-images-cbir/…/orig"}}]}
```

* The search opens at `https://yandex.com/images/search?rpt=imageview&cbir_id=<id>`.
* The `originalImageUrl` is a normal public image URL on Yandex's CDN, so it also serves
  every engine that only accepts a URL (`?rpt=imageview&url=…`,
  `lens.google.com/uploadbyurl?url=…`, `?iss=sbi&q=imgurl:…`, `tineye.com/search?url=…`).

If the Yandex upload fails, the JPEG goes to Litterbox (1 hour expiry) with one retry.
The permanent Catbox fallback is gone: a screenshot that leaves the device should expire.

## Encoding

One encode per selection, shared by every transport:

* longest side 1280 px (`ImageUtils.resizeBitmap`), JPEG quality 88;
* Base64 with `NO_WRAP` for the direct pages;
* a bounded per-selection URL cache (8 entries, keyed by size + allocation + generation
  id) so switching tabs never re-uploads.

## When a direct upload silently fails

Some engines do not answer with an error when they refuse an upload - Bing, in
particular, renders its full results shell with no search behind it in some regions or
account states (the HTML contains the scripts and strings that mention insights tokens,
but no media payload).

Each direct-upload tab therefore probes itself in `onPageFinished`:

* `isUploadedResultPage(engine, url)` checks that the redirect target is a results page
  (Lens' `vsrid`, Bing's `ccid`/`insightsToken`/`mediaurl`, TinEye's `/search/<hash>`),
  which also catches Google's bot check at `/sorry/index`;
* `hasUploadedResults(engine, bodyText)` looks for engine-specific *data* markers in the
  rendered page; for Bing that is the `"murl":"` media payload.

When either check fails, the tab is demoted (once) to a hosted-URL search: the JPEG is
uploaded to Yandex's CDN or Litterbox, and the same WebView is reloaded with
`?iss=sbi&q=imgurl:…` / `tineye.com/search?url=…` / `lens.google.com/uploadbyurl?url=…`.
The user sees a normal results page instead of an empty one.

## Failure handling

* An engine whose upload cannot be prepared simply has no tab; the others still work.
* If nothing at all can be prepared, the app falls back to Google Lens via the system
  share sheet with a saved file, and says so in a toast.
* Timeouts are 20 s per request, and cancellations propagate as
  `CancellationException` so a new selection aborts the previous upload.

## Logging

`adb logcat -s ImageSearchUploader` shows the Yandex parse result, Litterbox retries, and
the HTTP status of every failed upload. Screenshot bytes are never logged.
