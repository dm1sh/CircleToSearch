/*
 *
 *  * Copyright (C) 2025 AKS-Labs (original author)
 *  * Copyright (C) 2026 dm1sh
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 *  *
 *  * This program is distributed in the hope that it will be useful,
 *  * but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  * GNU General Public License for more details.
 *  *
 *  * You should have received a copy of the GNU General Public License
 *  * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 */

package dm1sh.CircleToSearch.utils

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.annotation.VisibleForTesting
import dm1sh.CircleToSearch.data.SearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Where the circled image ends up for a given engine.
 *
 * Two families exist:
 *  - engines Google/Bing/TinEye can be searched by posting the picture straight to the engine's
 *    own upload endpoint from inside the results WebView ([directUploadPage]). The picture never
 *    goes to a third-party file host, which is both more private and far more reliable.
 *  - Yandex needs a server-side step (its reverse-image API answers with a `cbir_id`), and every
 *    engine can still be reached by URL if we have a hosted image. [ImageSearchUploader] covers
 *    those paths.
 */
sealed interface ImageSearchTarget {
    /** Search [engine] by handing [pageHtml] to the WebView at [baseUrl] so it posts [image]. */
    data class DirectUpload(
        val engine: SearchEngine,
        val baseUrl: String,
        val pageHtml: String,
        /** JPEG bytes, kept so a failed upload can be retried through a hosted URL. */
        val imageBytes: ByteArray? = null,
    ) : ImageSearchTarget {
        override fun equals(other: Any?): Boolean =
            this === other || (other is DirectUpload && other.engine == engine && other.pageHtml == pageHtml)

        override fun hashCode(): Int = 31 * engine.hashCode() + pageHtml.hashCode()
    }

    /** Search [engine] with a URL that is already reachable by the service. */
    data class HostedUrl(
        val engine: SearchEngine,
        val searchUrl: String,
    ) : ImageSearchTarget
}

/**
 * Turns a bitmap into something every reverse image search engine accepts.
 *
 * Upload strategy, in order:
 *  1. Yandex: POST the JPEG to `yandex.com/images/search` with the `search-by-image` block; the
 *     JSON answer carries a `cbirId` and an `originalImageUrl` on `avatars.mds.yandex.net`.
 *     The `avatars` URL is a normal public image URL, so it also serves Google, Bing and TinEye.
 *  2. Litterbox (1 h expiry) as a temporary host.
 *  (The permanent Catbox fallback that upstream removed and this fork inherited is gone: kept
 *  screenshots must never be published forever.)
 */
object ImageSearchUploader {
    private const val TAG = "ImageSearchUploader"
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val TIMEOUT = 20_000
    private const val RETRIES = 2

    /** Engines that can only be searched by URL, i.e. that need a hosted copy of the picture. */
    fun requiresHostedImage(engine: SearchEngine): Boolean = !engine.supportsDirectUpload

    /** Longest side for uploads: big enough for visual search detail, small enough for slow links. */
    private const val MAX_UPLOAD_SIDE = 1280
    private const val JPEG_QUALITY = 88

    /** Result of a Yandex upload: the identifier used to open the search, plus its hosted image. */
    data class YandexUpload(val cbirId: String, val imageUrl: String)

    /** Per-selection memo so switching search tabs never re-uploads the same picture. */
    private val uploadCache = ConcurrentHashMap<String, String>()

    /**
     * Uploads [bitmap] and returns a public https URL, or null when every host failed.
     * Prefers Yandex's own CDN (fast, no third-party host) and falls back to Litterbox.
     */
    suspend fun uploadToImageHost(bitmap: Bitmap): String? {
        val key = bitmap.cacheKey()
        uploadCache[key]?.let {
            Log.d(TAG, "Reusing cached image URL")
            return it
        }
        val bytes = encodeForUpload(bitmap) ?: return null
        return uploadEncodedImage(bytes, key)
    }

    /**
     * Same as [uploadToImageHost], for an already-encoded payload.
     *
     * Used when a direct in-WebView upload turned out to be rejected: the bytes are already
     * in hand, so they are not re-encoded.
     */
    suspend fun uploadBytes(imageBytes: ByteArray): String? {
        val key = "bytes:${imageBytes.size}:${imageBytes.contentHashCode()}"
        uploadCache[key]?.let { return it }
        return uploadEncodedImage(imageBytes, key)
    }

    private suspend fun uploadEncodedImage(bytes: ByteArray, key: String): String? {
        val url = withContext(Dispatchers.IO) {
            yandexUpload(bytes)?.imageUrl ?: litterboxUploadWithRetry(bytes)
        } ?: return null
        uploadCache[key] = url
        // Keep the memo bounded: a handful of recent selections is plenty.
        if (uploadCache.size > 8) {
            uploadCache.keys.take(uploadCache.size - 8).forEach(uploadCache::remove)
        }
        return url
    }

    /** Yandex reverse image upload; returns the `cbir_id` plus the CDN URL of the uploaded copy. */
    suspend fun uploadToYandex(bitmap: Bitmap): YandexUpload? {
        val bytes = encodeForUpload(bitmap) ?: return null
        return withContext(Dispatchers.IO) { yandexUpload(bytes) }
    }

    /**
     * Resolves how [engine] should be searched for [bitmap].
     *
     * Google, Bing and TinEye are served by posting the image from inside the WebView; Yandex is
     * served by a Yandex-hosted URL when its upload works, and falls back to a temporary host.
     * Returns null when nothing could be prepared (the caller then offers Google Lens).
     */
    suspend fun resolveTarget(engine: SearchEngine, bitmap: Bitmap): ImageSearchTarget? {
        val bytes = encodeForUpload(bitmap) ?: return null
        if (engine.supportsDirectUpload) {
            val encoded = EncodedImage(
                base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                width = bitmap.width,
                height = bitmap.height,
                bytes = bytes,
            )
            return ImageSearchTarget.DirectUpload(
                engine = engine,
                baseUrl = directUploadBaseUrl(engine),
                pageHtml = directUploadPage(engine, encoded),
                imageBytes = bytes,
            )
        }
        // Everything else needs a reachable image URL. Yandex's own CDN is tried first because
        // it is fast and does not involve a third-party host.
        val uploaded = withContext(Dispatchers.IO) { yandexUpload(bytes) }
        val url = uploaded?.imageUrl ?: litterboxUploadWithRetry(bytes) ?: return null
        val searchUrl = if (engine == SearchEngine.Yandex) {
            yandexSearchUrl(cbirId = uploaded?.cbirId, imageUrl = url)
        } else {
            urlSearchUrl(engine, url)
        }
        return ImageSearchTarget.HostedUrl(engine, searchUrl)
    }

    internal data class EncodedImage(val base64: String, val width: Int, val height: Int, val bytes: ByteArray)

    // ---------------------------------------------------------------------------------------
    // Direct in-WebView upload
    // ---------------------------------------------------------------------------------------

    /** Origin the generated upload page must live on so the POST is same-site and keeps cookies. */
    fun directUploadBaseUrl(engine: SearchEngine): String = when (engine) {
        SearchEngine.Google -> "https://lens.google.com/"
        SearchEngine.Bing -> "https://www.bing.com/"
        SearchEngine.TinEye -> "https://tineye.com/"
        else -> "https://www.google.com/"
    }

    /**
     * Builds the self-submitting page that posts [image] to the engine's own upload form.
     *
     * Google Lens: multipart `encoded_image` on `/v3/upload`, plus the processed dimensions.
     * Bing: multipart `imageBin` with `cbir=sbi`.
     * TinEye: multipart `image` to `/search`.
     *
     * The page is generated locally (injected into the results WebView or loaded in a hidden
     * WebView), so no third-party URL is ever involved.
     */
    internal fun directUploadPage(engine: SearchEngine, image: EncodedImage): String {
        val (action, extraFields, fileField) = when (engine) {
            SearchEngine.Google -> Triple(
                "https://lens.google.com/v3/upload?st=${System.currentTimeMillis()}&ep=ccm&re=df&hl=en",
                "addText('processed_image_dimensions','${image.width},${image.height}');",
                "encoded_image",
            )
            SearchEngine.Bing -> Triple(
                "https://www.bing.com/images/search?view=detailv2&iss=sbiupload&FORM=SBIIDP",
                "addText('cbir','sbi');addText('imgurl','');",
                "imageBin",
            )
            SearchEngine.TinEye -> Triple(
                "https://tineye.com/search",
                "",
                "image",
            )
            else -> Triple("", "", "")
        }
        return """
            <!doctype html><html><head><meta name="viewport" content="width=device-width">
            <style>html,body{margin:0;height:100%;background:#0d0d0d;color:#ddd;
            font:14px sans-serif;display:flex;align-items:center;justify-content:center}</style></head>
            <body><p id="m">Uploading image…</p>
            <form id="f" method="POST" enctype="multipart/form-data" action="$action"></form>
            <script>
            var b64 = "${image.base64}";
            var bin = atob(b64), bytes = new Uint8Array(bin.length);
            for (var k = 0; k < bin.length; k++) bytes[k] = bin.charCodeAt(k);
            var dt = new DataTransfer();
            dt.items.add(new File([bytes], 'image.jpg', { type: 'image/jpeg' }));
            var f = document.getElementById('f');
            function addText(name, value) {
              var i = document.createElement('input'); i.type = 'hidden'; i.name = name; i.value = value;
              f.appendChild(i);
            }
            function addFile(name) {
              var i = document.createElement('input'); i.type = 'file'; i.name = name; i.files = dt.files;
              f.appendChild(i);
            }
            $extraFields
            addFile('$fileField');
            try { f.submit(); } catch (e) {
              document.getElementById('m').textContent = 'Could not upload the image.';
            }
            </script></body></html>
        """.trimIndent()
    }

    // ---------------------------------------------------------------------------------------
    // Direct-upload health probe
    // ---------------------------------------------------------------------------------------

    /**
     * Markers that only appear once the engine has actually searched the uploaded picture.
     *
     * Bing is the important one: in some regions its upload form renders the full results
     * shell (with all the scripts and strings that mention insights tokens) while no search
     * ever happened, so the *data* marker `"murl":"` is what distinguishes the two cases.
     */
    private val resultDataMarkers = mapOf(
        SearchEngine.Bing to listOf("\"murl\":\""),
    )

    /** True when [url] is the engine's own results page for an uploaded picture. */
    @VisibleForTesting
    internal fun isUploadedResultPage(engine: SearchEngine, url: String): Boolean {
        val lower = url.lowercase()
        // Interstitials that are never a results page, whatever they embed in their params
        // (Google's bot check carries the whole intended URL in ?continue=).
        val interstitial = listOf("sorry/index", "consent.google", "accounts.google.com", "captcha")
            .any { lower.contains(it) }
        if (interstitial) return false
        return when (engine) {
            // Lens redirects to google.com/search?vsrid=...; a rejected upload stays on /v3/upload.
            SearchEngine.Google -> lower.contains("vsrid=") || lower.contains("/search?")
            // A successful upload redirects to a detail view carrying ccid/insightsToken/mediaurl.
            SearchEngine.Bing -> lower.contains("ccid") ||
                lower.contains("insightstoken") ||
                lower.contains("mediaurl")
            // TinEye redirects to /search/<query hash>.
            SearchEngine.TinEye -> Regex("/search[/?][a-z0-9]{8,}").containsMatchIn(lower) ||
                lower.contains("query_hash")
            SearchEngine.Yandex -> lower.contains("cbir_id") || lower.contains("rpt=imageview")
            else -> true
        }
    }

    /** True when the rendered page contains data for the uploaded picture. */
    @VisibleForTesting
    internal fun hasUploadedResults(engine: SearchEngine, pageText: String): Boolean {
        val markers = resultDataMarkers[engine] ?: return true
        return markers.any { pageText.contains(it) }
    }

    /**
     * Clears the memoised URL so a retry after a failed direct upload is not served a stale
     * answer. Called when the UI gives up on the direct path.
     */
    fun forgetCachedUrl() {
        uploadCache.clear()
    }

    // ---------------------------------------------------------------------------------------
    // Hosted URLs
    // ---------------------------------------------------------------------------------------

    /** Yandex search for an uploaded picture: `cbir_id` when we have it, plain URL otherwise. */
    fun yandexSearchUrl(cbirId: String?, imageUrl: String): String =
        if (cbirId != null) {
            "https://yandex.com/images/search?rpt=imageview&cbir_id=${URLEncoder.encode(cbirId, "UTF-8")}"
        } else {
            "https://yandex.com/images/search?rpt=imageview&url=${URLEncoder.encode(imageUrl, "UTF-8")}"
        }

    /** Search URL for engines reached by hosted image URL. */
    fun urlSearchUrl(engine: SearchEngine, imageUrl: String): String {
        val encoded = URLEncoder.encode(imageUrl, "UTF-8")
        return when (engine) {
            SearchEngine.Google -> "https://lens.google.com/uploadbyurl?url=$encoded"
            SearchEngine.Bing -> "https://www.bing.com/images/search?view=detailv2&iss=sbi&q=imgurl:$encoded"
            SearchEngine.Yandex -> "https://yandex.com/images/search?rpt=imageview&url=$encoded"
            SearchEngine.TinEye -> "https://tineye.com/search?url=$encoded"
            else -> "https://www.google.com/searchbyimage?image_url=$encoded"
        }
    }

    // ---------------------------------------------------------------------------------------
    // Transport
    // ---------------------------------------------------------------------------------------

    /** Resizes and JPEG-encodes the bitmap once; every host reuses the same bytes. */
    fun encodeForUpload(bitmap: Bitmap): ByteArray? =
        try {
            val resized = ImageUtils.resizeBitmap(bitmap, MAX_UPLOAD_SIDE)
            try {
                ByteArrayOutputStream().use { output ->
                    check(resized.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                        "Bitmap encoder rejected the image"
                    }
                    output.toByteArray()
                }
            } finally {
                if (resized !== bitmap && !resized.isRecycled) resized.recycle()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Unable to encode image for search", error)
            null
        }

    /** Yandex' reverse image endpoint: multipart `upfile`, JSON answer with `cbirId`. */
    internal fun yandexUpload(imageBytes: ByteArray): YandexUpload? {
        val boundary = "----CircleToSearch" + UUID.randomUUID().toString().replace("-", "")
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(
                "https://yandex.com/images/search?rpt=imageview&format=json&request=" +
                    URLEncoder.encode(
                        "{\"blocks\":[{\"block\":\"b-page_type_search-by-image__link\"}]}",
                        "UTF-8",
                    ),
            )
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                doInput = true
                useCaches = false
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            DataOutputStream(connection.outputStream).use { out ->
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"upfile\"; filename=\"image.jpg\"\r\n")
                out.writeBytes("Content-Type: image/jpeg\r\n\r\n")
                out.write(imageBytes)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }
            if (code !in 200..299 || body.isNullOrBlank()) {
                Log.w(TAG, "Yandex upload failed: HTTP $code")
                return null
            }
            parseYandexUpload(body)
        } catch (error: InterruptedIOException) {
            Log.w(TAG, "Yandex upload timed out", error)
            null
        } catch (error: Exception) {
            Log.w(TAG, "Yandex upload error", error)
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Pulls `cbirId`/`originalImageUrl` out of Yandex' block JSON without a JSON dependency. */
    @VisibleForTesting
    internal fun parseYandexUpload(body: String): YandexUpload? {
        val cbir = Regex("\"cbirId\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
        val imageUrl = Regex("\"originalImageUrl\"\\s*:\\s*\"(https://[^\"]+)\"").find(body)?.groupValues?.get(1)
        if (cbir == null && imageUrl == null) return null
        LOG_LAST_YANDEX_CBIR = cbir
        return YandexUpload(cbirId = cbir.orEmpty(), imageUrl = imageUrl ?: "")
            .takeIf { it.imageUrl.startsWith("https://") }
    }

    /** Last successfully parsed Yandex id, for logging/diagnostics only. */
    @Volatile
    var LOG_LAST_YANDEX_CBIR: String? = null
        private set

    private suspend fun litterboxUploadWithRetry(imageBytes: ByteArray): String? {
        repeat(RETRIES) { attempt ->
            try {
                val result = runInterruptible(Dispatchers.IO) { uploadToLitterbox(imageBytes) }
                if (result != null) {
                    Log.d(TAG, "Uploaded to Litterbox on attempt ${attempt + 1}")
                    return result
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Litterbox attempt ${attempt + 1} failed", error)
            }
        }
        return null
    }

    private fun uploadToLitterbox(imageBytes: ByteArray): String? {
        var connection: HttpURLConnection? = null
        return try {
            val boundary = "----WebKitFormBoundary" + UUID.randomUUID().toString().replace("-", "")
            val url = URL("https://litterbox.catbox.moe/resources/internals/api.php")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                doInput = true
                useCaches = false
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            Log.d(TAG, "Uploading to Litterbox: ${imageBytes.size} bytes")
            DataOutputStream(connection.outputStream).use { dos ->
                dos.writeBytes("--$boundary\r\n")
                dos.writeBytes("Content-Disposition: form-data; name=\"reqtype\"\r\n\r\n")
                dos.writeBytes("fileupload\r\n")
                dos.writeBytes("--$boundary\r\n")
                dos.writeBytes("Content-Disposition: form-data; name=\"time\"\r\n\r\n")
                dos.writeBytes("1h\r\n")
                dos.writeBytes("--$boundary\r\n")
                dos.writeBytes("Content-Disposition: form-data; name=\"fileToUpload\"; filename=\"image.jpg\"\r\n")
                dos.writeBytes("Content-Type: image/jpeg\r\n\r\n")
                dos.write(imageBytes)
                dos.writeBytes("\r\n--$boundary--\r\n")
                dos.flush()
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.e(TAG, "Litterbox upload failed: HTTP $code")
                return null
            }
            validHttpsUrl(connection.inputStream.bufferedReader().use { it.readText() })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Litterbox upload error", error)
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun validHttpsUrl(candidate: String?): String? {
        val url = candidate?.trim()
        return if (url != null && url.startsWith("https://") && !url.contains(Regex("\\s"))) {
            url
        } else {
            Log.e(TAG, "Host returned invalid URL: $candidate")
            null
        }
    }

    // ---------------------------------------------------------------------------------------
    // Legacy helpers (kept for call sites and tests that still use them)
    // ---------------------------------------------------------------------------------------

    fun getGoogleLensUrl(imageUrl: String): String = urlSearchUrl(SearchEngine.Google, imageUrl)
    fun getGoogleImagesUrl(imageUrl: String): String =
        "https://www.google.com/searchbyimage?image_url=${URLEncoder.encode(imageUrl, "UTF-8")}"
    fun getBingUrl(imageUrl: String): String = urlSearchUrl(SearchEngine.Bing, imageUrl)
    fun getYandexUrl(imageUrl: String): String = urlSearchUrl(SearchEngine.Yandex, imageUrl)
    fun getTinEyeUrl(imageUrl: String): String = urlSearchUrl(SearchEngine.TinEye, imageUrl)

    /** True when a network is currently available; avoids pointless upload attempts offline. */
    fun hasNetwork(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun Bitmap.cacheKey(): String =
        "${width}x${height}:${allocationByteCount}:${generationId}"

    /** Rough progress hint for the UI: how big the payload will be, in KiB. */
    fun estimatedUploadKb(bitmap: Bitmap): Int {
        val scale = MAX_UPLOAD_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height, 1)
        val effective = if (scale < 1f) scale else 1f
        val pixels = (bitmap.width * effective) * (bitmap.height * effective)
        return (pixels * 0.35f / 1024f).roundToInt()
    }
}
