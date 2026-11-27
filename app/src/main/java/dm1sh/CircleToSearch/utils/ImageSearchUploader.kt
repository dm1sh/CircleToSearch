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
 * Turns a bitmap into a results URL for one reverse image search engine.
 *
 * Every engine is uploaded to **from the app** over plain HTTP; the WebView only ever loads
 * the finished results page. Uploading from inside the WebView is not an option: a generated
 * `data:`/base64 document cannot submit a multipart form in Chromium, so the tab just sits on
 * the local page (the "black screen" bug).
 *
 *  - Google Lens: `POST lens.google.com/v3/upload` answers `303` with a `vsrid` results URL.
 *  - TinEye: `POST tineye.com/api/v1/result_json/` answers with a `query_hash`.
 *  - Yandex: `POST yandex.com/images/search?format=json` answers with a `cbir_id` plus a
 *    public `originalImageUrl` on `avatars.mds.yandex.net`, which also serves Bing.
 *  - Bing: no public upload endpoint is reachable (its form rejects uploads with
 *    "Error loading source image"), so it searches the hosted URL instead.
 *
 * Hosting order for engines that need a URL: Yandex's CDN (no third-party host), then uguu.se
 * as a short-lived fallback. Litterbox started answering `500` and is no longer used.
 */
/**
 * Cookie access for the results WebView.
 *
 * Reverse image search engines bind an uploaded picture to the session that uploaded it -
 * Google answers the upload with `Set-Cookie: NID=…` and later checks the `vsrid` against
 * that cookie. Uploading from the app without touching the WebView's cookie jar produced a
 * result page whose thumbnail would not load and whose AI mode said the file had expired.
 * Sharing one jar in both directions fixes that: the upload sends the WebView's cookies and
 * stores the cookies the upload answers with.
 */
interface SearchCookieStore {
    fun cookiesFor(url: String): String?
    fun store(url: String, setCookieHeader: String)

    companion object {
        /** No-op store, for tests and for callers that only need a URL. */
        val NONE: SearchCookieStore = object : SearchCookieStore {
            override fun cookiesFor(url: String): String? = null
            override fun store(url: String, setCookieHeader: String) = Unit
        }
    }
}

object ImageSearchUploader {
    private const val TAG = "ImageSearchUploader"
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val TIMEOUT = 20_000

    /** Google's cookie wall: without one of these the upload answers a consent redirect. */
    private const val GOOGLE_CONSENT_COOKIE =
        "SOCS=CAISHAgBEhJnd3NfMjAyMzA4MTAtMF9SQzIaAmVuIAEaBgiA_LyaBg"

    /** Longest side for uploads: enough visual detail, small enough for slow links. */
    private const val MAX_UPLOAD_SIDE = 1280
    private const val JPEG_QUALITY = 88

    /** Result of uploading a picture: the URL to show, plus the hosted copy when there is one. */
    data class SearchTarget(
        val engine: SearchEngine,
        val url: String,
        val hostedImageUrl: String? = null,
    )

    internal data class YandexUpload(val cbirId: String, val imageUrl: String)

    /** Per-selection memo so switching search tabs never re-uploads the same picture. */
    private val targetCache = ConcurrentHashMap<String, SearchTarget>()

    /**
     * Prepares the results URL for [engine] and returns it, or null when the upload failed.
     *
     * [onHostedImage] reports a hosted copy as soon as one exists, so other engines can reuse
     * it without waiting for their own upload.
     */
    suspend fun prepareSearch(
        engine: SearchEngine,
        bitmap: Bitmap,
        cookies: SearchCookieStore = SearchCookieStore.NONE,
        onHostedImage: (String) -> Unit = {},
    ): SearchTarget? {
        val key = "${engine.displayName}:${bitmap.cacheKey()}"
        targetCache[key]?.let {
            Log.d(TAG, "Reusing prepared ${engine.displayName} search")
            return it
        }
        val bytes = encodeForUpload(bitmap) ?: return null
        // Every branch below performs network I/O. Running it on the caller's dispatcher
        // (the main thread during a search) threw NetworkOnMainThreadException, which the
        // per-upload catch reported as "upload failed" - the blank Google/TinEye tabs.
        val target = withContext(Dispatchers.IO) {
            when (engine) {
            // Google first asks Lens to fetch a hosted URL: Lens then stores its own copy,
            // which the results page can actually show. Uploading the bytes here instead
            // yields a `vsrid` that only the uploading request may read - the WebView gets a
            // broken thumbnail and AI mode answers "the uploaded file expired".
            SearchEngine.Google -> googleLensUpload(bytes, bitmap.width, bitmap.height, cookies)
                ?: googleLensByUrl(bytes, onHostedImage)
            SearchEngine.TinEye -> tinEyeUpload(bytes, cookies)
                ?: hostedFallback(engine, bytes, onHostedImage)
            SearchEngine.Yandex, SearchEngine.Bing -> {
                val hosted = hostedImageUrl(bytes)
                if (hosted == null) {
                    Log.e(TAG, "No image host available for ${engine.displayName}")
                    null
                } else {
                    onHostedImage(hosted)
                    val yandexId = lastYandexCbirId
                    SearchTarget(
                        engine = engine,
                        url = if (engine == SearchEngine.Yandex && yandexId != null) {
                            yandexSearchUrl(yandexId, hosted)
                        } else {
                            urlSearchUrl(engine, hosted)
                        },
                        hostedImageUrl = hosted,
                    )
                }
            }
            else -> {
                val hosted = hostedImageUrl(bytes) ?: return@withContext null
                onHostedImage(hosted)
                SearchTarget(engine, urlSearchUrl(engine, hosted), hosted)
            }
            }
        } ?: return null
        targetCache[key] = target
        if (targetCache.size > 8) {
            targetCache.keys.take(targetCache.size - 8).forEach(targetCache::remove)
        }
        return target
    }

    /**
     * Google Lens search where Lens fetches the picture itself
     * (`lens.google.com/uploadbyurl?url=…` -> `303` with a `vsrid` results URL).
     */
    private suspend fun googleLensByUrl(
        imageBytes: ByteArray,
        onHostedImage: (String) -> Unit,
    ): SearchTarget? {
        val hosted = hostedImageUrl(imageBytes) ?: return null
        onHostedImage(hosted)
        return try {
            val url = URL("https://lens.google.com/uploadbyurl?url=${URLEncoder.encode(hosted, "UTF-8")}")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Cookie", GOOGLE_CONSENT_COOKIE)
            }
            try {
                val code = connection.responseCode
                val location = connection.getHeaderField("Location")
                Log.d(TAG, "Google Lens by URL: HTTP $code, Location=${location?.take(60)}")
                if (code in 300..399 && location != null) {
                    SearchTarget(SearchEngine.Google, absoluteGoogleUrl(location), hosted)
                } else {
                    null
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: InterruptedIOException) {
            Log.w(TAG, "Google Lens by URL timed out", error)
            null
        } catch (error: android.os.NetworkOnMainThreadException) {
            throw IllegalStateException("Google Lens lookup must run off the main thread", error)
        } catch (error: Exception) {
            Log.w(TAG, "Google Lens by URL failed", error)
            null
        }
    }

    /** Hosted-URL search for [engine], used when its own upload endpoint fails. */
    private suspend fun hostedFallback(
        engine: SearchEngine,
        imageBytes: ByteArray,
        onHostedImage: (String) -> Unit,
    ): SearchTarget? {
        val hosted = hostedImageUrl(imageBytes) ?: return null
        onHostedImage(hosted)
        Log.w(TAG, "${engine.displayName} direct upload failed; using a hosted URL")
        return SearchTarget(engine, urlSearchUrl(engine, hosted), hosted)
    }

    /** Clears memoised targets; called when the selection changes. */
    fun clearCache() {
        targetCache.clear()
        hostedCache.clear()
        lastYandexCbirId = null
    }

    /**
     * Uploads [bitmap] to the first working host and returns a public https URL, or null.
     * Kept for callers that only need a hosted copy (camera search, share fallbacks).
     */
    suspend fun uploadToImageHost(bitmap: Bitmap): String? {
        val bytes = encodeForUpload(bitmap) ?: return null
        return hostedImageUrl(bytes)
    }

    // ---------------------------------------------------------------------------------------
    // Per-engine uploads
    // ---------------------------------------------------------------------------------------

    /** Google Lens: the `303` Location header *is* the results URL. */
    private fun googleLensUpload(
        imageBytes: ByteArray,
        width: Int,
        height: Int,
        cookies: SearchCookieStore,
    ): SearchTarget? {
        val boundary = "----CircleToSearch" + UUID.randomUUID().toString().replace("-", "")
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(
                "https://lens.google.com/v3/upload?st=${System.currentTimeMillis() / 1000}" +
                    "&ep=ccm&re=df&hl=en",
            )
            connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "POST"
                doOutput = true
                doInput = true
                useCaches = false
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Cookie", buildCookieHeader(cookies))
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            DataOutputStream(connection.outputStream).use { out ->
                writeFilePart(out, boundary, "encoded_image", "image.jpg", imageBytes)
                writeTextPart(out, boundary, "processed_image_dimensions", "$width,$height")
                out.writeBytes("--$boundary--\r\n")
                out.flush()
            }
            val code = connection.responseCode
            val location = connection.getHeaderField("Location")
            // Hand the upload's own session cookies to the WebView before it opens the result.
            persistSetCookies(connection, listOf("https://lens.google.com/", "https://www.google.com/"), cookies)
            Log.d(TAG, "Google Lens upload: HTTP $code, Location=${location?.take(60)}")
            if (code in 300..399 && location != null) {
                SearchTarget(SearchEngine.Google, absoluteGoogleUrl(location))
            } else {
                // Some sessions answer 200 with the results page inline instead of a redirect.
                val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }
                val vsrid = body?.let { Regex("vsrid=([A-Za-z0-9_-]{8,})").find(it)?.groupValues?.get(1) }
                    ?: connection.getHeaderField("X-Lens-Vsrid")
                if (vsrid != null) {
                    SearchTarget(
                        SearchEngine.Google,
                        "https://www.google.com/search?vsrid=$vsrid&udm=26&hl=en",
                    )
                } else {
                    Log.w(TAG, "Google Lens upload produced no results URL (HTTP $code)")
                    null
                }
            }
        } catch (error: InterruptedIOException) {
            Log.w(TAG, "Google Lens upload timed out", error)
            null
        } catch (error: android.os.NetworkOnMainThreadException) {
            // A programming error, not a network failure: surface it loudly.
            throw IllegalStateException("Google Lens upload must run off the main thread", error)
        } catch (error: Exception) {
            Log.w(TAG, "Google Lens upload error", error)
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Absolute URL for a Location header, which is absolute in practice but cheap to guard. */
    @VisibleForTesting
    internal fun absoluteGoogleUrl(location: String): String = when {
        location.startsWith("https://") -> location
        location.startsWith("/") -> "https://www.google.com$location"
        else -> "https://www.google.com/$location"
    }

    /** TinEye: the JSON API answers with a `query_hash` that addresses the results page. */
    private fun tinEyeUpload(imageBytes: ByteArray, cookies: SearchCookieStore): SearchTarget? {
        val boundary = "----CircleToSearch" + UUID.randomUUID().toString().replace("-", "")
        var connection: HttpURLConnection? = null
        return try {
            val url = URL("https://tineye.com/api/v1/result_json/?sort=score&order=desc")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                doInput = true
                useCaches = false
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cookie", cookies.cookiesFor("https://tineye.com/").orEmpty())
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            DataOutputStream(connection.outputStream).use { out ->
                writeFilePart(out, boundary, "image", "image.jpg", imageBytes)
                out.writeBytes("--$boundary--\r\n")
                out.flush()
            }
            val code = connection.responseCode
            persistSetCookies(connection, listOf("https://tineye.com/"), cookies)
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }
            Log.d(TAG, "TinEye upload: HTTP $code")
            val hash = body?.let { Regex("\"query_hash\"\\s*:\\s*\"([a-f0-9]{16,})\"").find(it)?.groupValues?.get(1) }
            if (hash != null) {
                SearchTarget(
                    SearchEngine.TinEye,
                    "https://tineye.com/search/$hash?sort=score&order=desc",
                )
            } else {
                Log.w(TAG, "TinEye upload produced no query hash (HTTP $code)")
                null
            }
        } catch (error: InterruptedIOException) {
            Log.w(TAG, "TinEye upload timed out", error)
            null
        } catch (error: android.os.NetworkOnMainThreadException) {
            // A programming error, not a network failure: surface it loudly.
            throw IllegalStateException("TinEye upload must run off the main thread", error)
        } catch (error: Exception) {
            Log.w(TAG, "TinEye upload error", error)
            null
        } finally {
            connection?.disconnect()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Hosting
    // ---------------------------------------------------------------------------------------

    /** One hosted copy per encoded image, reused by every engine in the same search. */
    private val hostedCache = ConcurrentHashMap<String, String>()

    /** Yandex CDN first (no third party), uguu.se as a short-lived fallback. */
    private suspend fun hostedImageUrl(imageBytes: ByteArray): String? {
        val key = "${imageBytes.size}:${imageBytes.contentHashCode()}"
        hostedCache[key]?.let { return it }
        val uploaded = uploadToHosts(imageBytes)
        if (uploaded != null) hostedCache[key] = uploaded
        return uploaded
    }

    private suspend fun uploadToHosts(imageBytes: ByteArray): String? {
        withContext(Dispatchers.IO) { yandexUpload(imageBytes) }?.let { yandex ->
            lastYandexCbirId = yandex.cbirId.ifBlank { null }
            if (yandex.imageUrl.isNotBlank()) return yandex.imageUrl
        }
        currentCoroutineContext().ensureActive()
        return withContext(Dispatchers.IO) { uguuUpload(imageBytes) }
    }

    @Volatile
    private var lastYandexCbirId: String? = null

    /** Yandex reverse image endpoint: multipart `upfile`, JSON answer with `cbirId`. */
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
                writeFilePart(out, boundary, "upfile", "image.jpg", imageBytes)
                out.writeBytes("--$boundary--\r\n")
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
        } catch (error: android.os.NetworkOnMainThreadException) {
            // A programming error, not a network failure: surface it loudly.
            throw IllegalStateException("Yandex upload must run off the main thread", error)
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
        val imageUrl = Regex("\"originalImageUrl\"\\s*:\\s*\"(https://[^\"]+)\"")
            .find(body)?.groupValues?.get(1)
        if (imageUrl == null || !imageUrl.startsWith("https://")) return null
        return YandexUpload(cbirId = cbir.orEmpty(), imageUrl = imageUrl)
    }

    /** uguu.se: temporary file host; answers with a bare URL or a JSON document. */
    internal fun uguuUpload(imageBytes: ByteArray): String? {
        val boundary = "----CircleToSearch" + UUID.randomUUID().toString().replace("-", "")
        var connection: HttpURLConnection? = null
        return try {
            val url = URL("https://uguu.se/upload?output=json")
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
                writeFilePart(out, boundary, "files[]", "image.jpg", imageBytes)
                out.writeBytes("--$boundary--\r\n")
                out.flush()
            }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }
            if (code !in 200..299 || body.isNullOrBlank()) {
                Log.w(TAG, "uguu upload failed: HTTP $code")
                return null
            }
            parseUguuUpload(body)
        } catch (error: InterruptedIOException) {
            Log.w(TAG, "uguu upload timed out", error)
            null
        } catch (error: android.os.NetworkOnMainThreadException) {
            // A programming error, not a network failure: surface it loudly.
            throw IllegalStateException("uguu upload must run off the main thread", error)
        } catch (error: Exception) {
            Log.w(TAG, "uguu upload error", error)
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Accepts both uguu response shapes: `{"files":[{"url":"…"}]}` and a bare URL line. */
    @VisibleForTesting
    internal fun parseUguuUpload(body: String): String? {
        val json = Regex("\"url\"\\s*:\\s*\"(https:\\\\?/\\\\?/[^\"]+)\"").find(body)?.groupValues?.get(1)
            ?.replace("\\/", "/")
        val bare = Regex("https://[^\\s\"']+").find(body)?.value
        return (json ?: bare)?.trim()?.takeIf { it.startsWith("https://") }
    }

    /** The WebView's cookies plus the consent cookie Google needs for the upload endpoint. */
    private fun buildCookieHeader(cookies: SearchCookieStore): String {
        val existing = listOf("https://lens.google.com/", "https://www.google.com/")
            .mapNotNull { cookies.cookiesFor(it) }
            .flatMap { it.split(";") }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val hasConsent = existing.any { it.startsWith("SOCS=") || it.startsWith("CONSENT=") }
        val all = if (hasConsent) existing else existing + GOOGLE_CONSENT_COOKIE
        return all.distinctBy { it.substringBefore("=") }.joinToString("; ")
    }

    /** Copies every `Set-Cookie` the upload answered with into the WebView's jar. */
    private fun persistSetCookies(
        connection: HttpURLConnection,
        urls: List<String>,
        cookies: SearchCookieStore,
    ) {
        val headers = connection.headerFields
            .filterKeys { it?.equals("Set-Cookie", ignoreCase = true) == true }
            .values.flatten()
        for (header in headers) {
            for (url in urls) cookies.store(url, header)
        }
    }

    private fun writeFilePart(
        out: DataOutputStream,
        boundary: String,
        fieldName: String,
        fileName: String,
        bytes: ByteArray,
    ) {
        out.writeBytes("--$boundary\r\n")
        out.writeBytes(
            "Content-Disposition: form-data; name=\"$fieldName\"; filename=\"$fileName\"\r\n",
        )
        out.writeBytes("Content-Type: image/jpeg\r\n\r\n")
        out.write(bytes)
        out.writeBytes("\r\n")
    }

    private fun writeTextPart(
        out: DataOutputStream,
        boundary: String,
        fieldName: String,
        value: String,
    ) {
        out.writeBytes("--$boundary\r\n")
        out.writeBytes("Content-Disposition: form-data; name=\"$fieldName\"\r\n\r\n")
        out.writeBytes("$value\r\n")
    }

    // ---------------------------------------------------------------------------------------
    // URLs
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
    // Encoding and diagnostics
    // ---------------------------------------------------------------------------------------

    /** Resizes and JPEG-encodes the bitmap once; every engine reuses the same bytes. */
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

    private fun Bitmap.cacheKey(): String =
        "${width}x${height}:${allocationByteCount}:${generationId}"

    /** True when a network is currently available; avoids pointless upload attempts offline. */
    fun hasNetwork(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Rough size hint for the UI, in KiB. */
    fun estimatedUploadKb(bitmap: Bitmap): Int {
        val scale = MAX_UPLOAD_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height, 1)
        val effective = if (scale < 1f) scale else 1f
        val pixels = (bitmap.width * effective) * (bitmap.height * effective)
        return (pixels * 0.35f / 1024f).roundToInt()
    }
}

/**
 * [SearchCookieStore] backed by the WebView cookie jar, so an upload and the page that shows
 * its result share one session.
 *
 * `CookieManager.getCookie` is synchronous and warms its cache in the background; it is read
 * on a background thread by the uploader, and `flush()` makes new cookies durable before the
 * results WebView loads.
 */
class WebViewCookieStore : SearchCookieStore {
    private val manager = android.webkit.CookieManager.getInstance()

    override fun cookiesFor(url: String): String? = try {
        manager.getCookie(url)
    } catch (error: Exception) {
        android.util.Log.w("ImageSearchUploader", "Could not read WebView cookies", error)
        null
    }

    override fun store(url: String, setCookieHeader: String) {
        try {
            manager.setCookie(url, setCookieHeader)
            manager.flush()
        } catch (error: Exception) {
            android.util.Log.w("ImageSearchUploader", "Could not store WebView cookie", error)
        }
    }
}
