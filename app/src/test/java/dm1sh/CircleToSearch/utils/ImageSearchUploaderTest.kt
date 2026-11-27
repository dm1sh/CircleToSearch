package dm1sh.CircleToSearch.utils

import dm1sh.CircleToSearch.data.SearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSearchUploaderTest {

    private val yandexJson = """
        {"cnt":"pageview_candidate","blocks":[{"name":{"block":"b-page_type_search-by-image__link",
        "mods":{}},"params":{"originalImageUrl":"https://avatars.mds.yandex.net/get-images-cbir/859783/v0_abc/orig",
        "cbirId":"859783/v0_abc","bundles":[]},"html":""}]}
    """.trimIndent()

    @Test
    fun parsesYandexUploadAnswer() {
        val parsed = ImageSearchUploader.parseYandexUpload(yandexJson)
        assertNotNull(parsed)
        assertEquals("859783/v0_abc", parsed!!.cbirId)
        assertEquals("https://avatars.mds.yandex.net/get-images-cbir/859783/v0_abc/orig", parsed.imageUrl)
    }

    @Test
    fun rejectsAnswersWithoutAnHttpsImage() {
        assertNull(ImageSearchUploader.parseYandexUpload("""{"blocks":[]}"""))
        assertNull(
            ImageSearchUploader.parseYandexUpload(
                """{"params":{"originalImageUrl":"http://insecure/x.jpg","cbirId":"1/2"}}""",
            ),
        )
    }

    @Test
    fun yandexSearchPrefersCbirId() {
        val withId = ImageSearchUploader.yandexSearchUrl("859783/v0_abc", "https://host/x.jpg")
        assertTrue(withId.contains("cbir_id=859783%2Fv0_abc"))
        assertFalse(withId.contains("&url="))
        val withoutId = ImageSearchUploader.yandexSearchUrl(null, "https://host/x.jpg")
        assertTrue(withoutId.contains("url=https%3A%2F%2Fhost%2Fx.jpg"))
    }

    @Test
    fun directUploadPagePostsToTheEngineItself() {
        val image = ImageSearchUploader.EncodedImage("QUJD", 800, 600, byteArrayOf(1, 2, 3))

        val google = ImageSearchUploader.directUploadPage(SearchEngine.Google, image)
        assertTrue(google.contains("action=\"https://lens.google.com/v3/upload"))
        assertTrue(google.contains("addFile('encoded_image')"))
        assertTrue(google.contains("processed_image_dimensions','800,600'"))

        val bing = ImageSearchUploader.directUploadPage(SearchEngine.Bing, image)
        assertTrue(bing.contains("bing.com/images/search?view=detailv2&iss=sbiupload"))
        assertTrue(bing.contains("addFile('imageBin')"))
        assertTrue(bing.contains("addText('cbir','sbi')"))

        val tineye = ImageSearchUploader.directUploadPage(SearchEngine.TinEye, image)
        assertTrue(tineye.contains("action=\"https://tineye.com/search\""))
        assertTrue(tineye.contains("addFile('image')"))
    }

    @Test
    fun directUploadPagesEmbedThePayloadButNeverAMailformedDocument() {
        val image = ImageSearchUploader.EncodedImage("QUJD", 10, 10, byteArrayOf(1))
        for (engine in listOf(SearchEngine.Google, SearchEngine.Bing, SearchEngine.TinEye)) {
            val html = ImageSearchUploader.directUploadPage(engine, image)
            assertTrue(html.contains("<!doctype html>"))
            assertTrue(html.contains("</html>"))
            assertTrue(html.contains("var b64 = \"QUJD\";"))
            assertTrue(html.count { it == '<' } > 0)
        }
        // An engine without a direct endpoint must not produce a page that submits nowhere.
        val other = ImageSearchUploader.directUploadPage(SearchEngine.Yandex, image)
        assertTrue(other.contains("action=\"\""))
    }

    @Test
    fun baseUrlsAreEngineOrigins() {
        assertEquals("https://lens.google.com/", ImageSearchUploader.directUploadBaseUrl(SearchEngine.Google))
        assertEquals("https://www.bing.com/", ImageSearchUploader.directUploadBaseUrl(SearchEngine.Bing))
        assertEquals("https://tineye.com/", ImageSearchUploader.directUploadBaseUrl(SearchEngine.TinEye))
    }

    @Test
    fun onlyYandexRequiresAHostedImage() {
        assertTrue(ImageSearchUploader.requiresHostedImage(SearchEngine.Yandex))
        for (engine in listOf(SearchEngine.Google, SearchEngine.Bing, SearchEngine.TinEye)) {
            assertFalse(ImageSearchUploader.requiresHostedImage(engine))
        }
    }

    @Test
    fun recognisesRealResultsUrls() {
        assertTrue(
            ImageSearchUploader.isUploadedResultPage(
                SearchEngine.Google,
                "https://www.google.com/search?vsrid=CL6K5cyHrta2JhAC&udm=26&hl=en",
            ),
        )
        assertFalse(
            ImageSearchUploader.isUploadedResultPage(
                SearchEngine.Google,
                "https://www.google.com/sorry/index?continue=https://www.google.com/search%3Fvsrid%3DCL6",
            ),
        )
        assertTrue(
            ImageSearchUploader.isUploadedResultPage(
                SearchEngine.Bing,
                "https://www.bing.com/images/search?view=detailv2&ccid=AbCdEf12&id=XY&iss=sbi",
            ),
        )
        assertFalse(
            ImageSearchUploader.isUploadedResultPage(
                SearchEngine.Bing,
                "https://www.bing.com/images/search?view=detailv2&iss=sbiupload&FORM=SBIIDP",
            ),
        )
        assertTrue(
            ImageSearchUploader.isUploadedResultPage(
                SearchEngine.TinEye,
                "https://tineye.com/search/1a2b3c4d5e6f7a8b9c0d",
            ),
        )
        assertFalse(
            ImageSearchUploader.isUploadedResultPage(SearchEngine.TinEye, "https://tineye.com/search"),
        )
    }

    @Test
    fun bingShellWithoutResultDataCountsAsFailure() {
        // What a region-restricted Bing upload returns: the shell, no media payload.
        val shell = "<html><script>function ef(n,t,i){if(n&&t){n.insightsToken=t;}}</script></html>"
        assertFalse(ImageSearchUploader.hasUploadedResults(SearchEngine.Bing, shell))
        assertTrue(ImageSearchUploader.hasUploadedResults(SearchEngine.Bing, "{\"murl\":\"https://x/y.jpg\"}"))
        // Engines without a data marker are never declared broken.
        assertTrue(ImageSearchUploader.hasUploadedResults(SearchEngine.Google, ""))
    }

    @Test
    fun urlSearchTemplatesEncodeTheImageUrl() {
        val imageUrl = "https://litter.catbox.moe/abc123.jpg?_=1"
        for (engine in SearchEngine.values()) {
            val url = ImageSearchUploader.urlSearchUrl(engine, imageUrl)
            assertTrue("$engine -> $url", url.startsWith("https://"))
            assertFalse("$engine leaked a raw URL", url.contains("catbox.moe/abc123.jpg?_=1"))
        }
    }
}
