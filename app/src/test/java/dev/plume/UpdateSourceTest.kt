package dev.plume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSourceTest {
    private val apiJson = """
        {
          "tag_name": "v1.23.2",
          "assets": [
            {"name": "release_notes.md", "browser_download_url": "https://example.test/notes.md"},
            {"name": "GrowQuiz-v1.23.2.apk",
             "browser_download_url": "https://github.com/1zzzzzlll/GrowQuizLauncher/releases/download/v1.23.2/GrowQuiz-v1.23.2.apk"}
          ]
        }
    """

    @Test
    fun apiJsonUsesTheApkAssetAndStripsTheTagPrefix() {
        val latest = UpdateSource.parseApi(apiJson)!!
        assertEquals("1.23.2", latest.version)
        assertEquals(
            "https://github.com/1zzzzzlll/GrowQuizLauncher/releases/download/v1.23.2/GrowQuiz-v1.23.2.apk",
            latest.url,
        )
    }

    @Test
    fun apiJsonWithoutAnApkAssetFallsBackToTheStandardFileName() {
        val latest = UpdateSource.parseApi("""{"tag_name":"v1.24.0","assets":[]}""")!!
        assertEquals("1.24.0", latest.version)
        assertEquals(UpdateSource.releaseUrl("1.24.0"), latest.url)
        assertEquals(
            "https://github.com/1zzzzzlll/GrowQuizLauncher/releases/download/v1.24.0/GrowQuiz-v1.24.0.apk",
            latest.url,
        )
    }

    @Test
    fun apiJsonWithNoUsableTagIsRejected() {
        assertNull(UpdateSource.parseApi("""{"tag_name":"nightly"}"""))
        assertNull(UpdateSource.parseApi("""{"message":"API rate limit exceeded"}"""))
        assertNull(UpdateSource.parseApi("<html>blocked</html>"))
    }

    @Test
    fun atomFeedTakesTheNewestEntry() {
        val feed = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <id>tag:github.com,2008:/1zzzzzlll/GrowQuizLauncher/releases</id>
              <entry>
                <id>tag:github.com,2008:Repository/1/v1.24.0</id>
                <link rel="alternate" type="text/html"
                      href="https://github.com/1zzzzzlll/GrowQuizLauncher/releases/tag/v1.24.0"/>
                <title>v1.24.0</title>
              </entry>
              <entry>
                <link href="https://github.com/1zzzzzlll/GrowQuizLauncher/releases/tag/v1.23.2"/>
                <title>v1.23.2</title>
              </entry>
            </feed>
        """.trimIndent()
        assertEquals("1.24.0", UpdateSource.parseAtom(feed))
    }

    @Test
    fun atomEntryWithoutTagLinkFallsBackToItsTitle() {
        val feed = """
            <feed><entry><title>v1.25.1</title></entry></feed>
        """.trimIndent()
        assertEquals("1.25.1", UpdateSource.parseAtom(feed))
    }

    @Test
    fun atomGarbageIsRejected() {
        assertNull(UpdateSource.parseAtom("<html><body>no feed</body></html>"))
        assertNull(UpdateSource.parseAtom(""))
        assertNull(UpdateSource.parseAtom("<feed><entry><title>latest</title></entry></feed>"))
    }

    @Test
    fun downloadStartsDirectThenEveryProxy() {
        val url = UpdateSource.releaseUrl("1.23.2")
        val candidates = UpdateSource.downloadCandidates(url)
        assertEquals(url, candidates.first())
        assertEquals(UpdateSource.PROXIES.size + 1, candidates.size)
        for ((index, proxy) in UpdateSource.PROXIES.withIndex()) {
            assertEquals(proxy + url, candidates[index + 1])
        }
        assertTrue(UpdateSource.PROXIES.all { it.startsWith("https://") && it.endsWith("/") })
    }
}