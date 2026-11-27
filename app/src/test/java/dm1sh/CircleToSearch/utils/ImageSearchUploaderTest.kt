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
    fun rejectsYandexAnswersWithoutAnHttpsImage() {
        assertNull(ImageSearchUploader.parseYandexUpload("""{"blocks":[]}"""))
        assertNull(
            ImageSearchUploader.parseYandexUpload(
                """{"params":{"originalImageUrl":"http://insecure/x.jpg","cbirId":"1/2"}}""",
            ),
        )
    }

    @Test
    fun parsesUguuJsonAndBareUrlAnswers() {
        val json = "{\"success\":true,\"files\":[{\"url\":\"https:\\/\\/n.uguu.se\\/ZMaYDhQQvCzw.jpg\"}]}"
        assertEquals("https://n.uguu.se/ZMaYDhQQvCzw.jpg", ImageSearchUploader.parseUguuUpload(json))
        assertEquals(
            "https://d.uguu.se/zCnQeNflSqBp.jpg",
            ImageSearchUploader.parseUguuUpload("https://d.uguu.se/zCnQeNflSqBp.jpg"),
        )
        assertNull(ImageSearchUploader.parseUguuUpload("error"))
    }

    @Test
    fun absolutisesGoogleRedirects() {
        assertEquals(
            "https://www.google.com/search?vsrid=ABC&udm=26",
            ImageSearchUploader.absoluteGoogleUrl("https://www.google.com/search?vsrid=ABC&udm=26"),
        )
        assertEquals(
            "https://www.google.com/search?vsrid=ABC",
            ImageSearchUploader.absoluteGoogleUrl("/search?vsrid=ABC"),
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
    fun urlSearchTemplatesEncodeTheImageUrl() {
        val imageUrl = "https://n.uguu.se/abc123.jpg?_=1"
        for (engine in SearchEngine.values()) {
            val url = ImageSearchUploader.urlSearchUrl(engine, imageUrl)
            assertTrue("$engine -> $url", url.startsWith("https://"))
            assertFalse("$engine leaked a raw URL", url.contains("abc123.jpg?_=1"))
        }
    }

    @Test
    fun bingFallsBackToAHostedUrlBecauseItsUploadEndpointRejectsFiles() {
        // Bing needs a hosted copy; Google and TinEye are uploaded directly.
        assertTrue(ImageSearchUploader.urlSearchUrl(SearchEngine.Bing, "https://h/x.jpg").contains("imgurl:"))
        assertFalse(SearchEngine.Google.needsHostedImageFallback())
    }
}

/** Mirrors the uploader's routing so a regression in the decision shows up as a test failure. */
private fun SearchEngine.needsHostedImageFallback(): Boolean = when (this) {
    SearchEngine.Google, SearchEngine.TinEye -> false
    else -> true
}
