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

## Uploads from the app, not from the WebView

Every engine is uploaded to over plain HTTP from the app; the WebView only loads the
finished results URL.

> **Why not from inside the WebView?** An earlier version generated an HTML page that
> base64-decoded the JPEG and submitted a multipart form from a `data:` document loaded
> with `loadDataWithBaseURL`. Chromium refuses that navigation, so the tab stayed on the
> local page - the black screen reported on the first search. Do not reintroduce it.

Per engine:

* **Google Lens** - `POST https://lens.google.com/v3/upload` with `encoded_image` and
  `processed_image_dimensions`. The response is `303` with the results URL in `Location`
  (`https://www.google.com/search?vsrid=…&udm=26`) and a `Set-Cookie: NID=…`. A `SOCS`
  consent cookie is sent, or the response becomes a consent redirect.

## The upload and the WebView share one cookie session

A `vsrid` only authorises reads from the session that created it. Uploading from the app's
own HTTP connection therefore produced a results page with a broken thumbnail, and AI mode
answered "the uploaded file expired or you don't have access to it": the WebView had none of
the cookies the upload received.

`prepareSearch(..., cookies = SearchCookieStore)` fixes this. Two calls cross the boundary:

* `cookiesFor(url)` - the cookies the results WebView already holds for the engine's own
  domains (`lens.google.com`, `www.google.com`), sent with the upload so both sides are the
  same visitor;
* `store(url, setCookieHeader)` - every `Set-Cookie` from the upload response, copied into
  the WebView's jar and flushed before the results page loads.

`WebViewCookieStore` implements both on `CookieManager`. `SearchCookieStore.NONE` is the
no-op used by tests and by callers that do not open a WebView. The picture itself is only
ever sent to the engine that answers the search - no third-party host is involved.

* **TinEye** - `POST https://tineye.com/api/v1/result_json/?sort=score&order=desc` with
  `image`. The JSON answer carries `query_hash`, which addresses the results page:
  `https://tineye.com/search/<hash>?sort=score&order=desc`. The hash alone authorises the
  page, so this call needs no cookie session and is left as it was.
* **Bing** - no reachable upload endpoint: `POST …/images/search?iss=sbiupload` with
  `imageBin` answers `200` with "Error loading source image. This image cannot be saved."
  even with cookies minted from the Bing home page, so Bing searches a hosted URL
  (`…&iss=sbi&q=imgurl:…`).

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

If the Yandex upload fails, the JPEG goes to uguu.se as a short-lived fallback. Litterbox
(which this app used before) now answers `500` and is no longer called, and the permanent
Catbox fallback is gone for good: a screenshot that leaves the device should expire.

## Encoding

One encode per selection, shared by every engine:

* longest side 1280 px (`ImageUtils.resizeBitmap`), JPEG quality 88;
* Base64 with `NO_WRAP` for the direct pages;
* a bounded per-selection cache of prepared results (8 entries, keyed by engine + size +
  allocation + generation id) so switching tabs never re-uploads.

## Failure handling

* An engine whose upload fails simply has no tab; the others still work.
* If nothing at all can be prepared, the app falls back to Google Lens via the system
  share sheet with a saved file, and says so in a toast.
* Timeouts are 20 s per request, and cancellations propagate as
  `CancellationException` so a new selection aborts the previous upload.
* Long press on a result link offers "Copy link" / "Open in browser".

## Logging

`adb logcat -s ImageSearchUploader` shows the Yandex parse result, Litterbox retries, and
the HTTP status of every failed upload. Screenshot bytes are never logged.
