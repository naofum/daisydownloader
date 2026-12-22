package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.crawl.PageCrawler
import com.github.naofum.daisydownloader.core.crawl.OkHttpPageFetcher
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

class PageCrawlerTest {

    private lateinit var server: MockWebServer
    private val fetcher = OkHttpPageFetcher()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun enqueueHtml(html: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "text/html; charset=UTF-8")
                .setBody(html),
        )
    }

    private fun indexHtml(): String = """
        <html><head><title>トップページ</title></head><body>
        <h1>音声版トップ</h1>
        <a href="/audio/top.mp3">トップ音声</a>
        <a href="/page1.html">ページ1</a>
        <a href="/page2.html">ページ2</a>
        <a href="http://example.invalid/other.html">外部サイト</a>
        <a href="/doc.pdf">PDF</a>
        </body></html>
    """.trimIndent()

    private fun pageHtml(title: String, audioName: String, audioTitle: String, extraLinks: String = ""): String = """
        <html><head><title>$title</title></head><body>
        <h1>$title</h1>
        <a href="/audio/$audioName">$audioTitle</a>
        $extraLinks
        </body></html>
    """.trimIndent()

    private fun startUrl(path: String = "/index.html"): String = server.url(path).toString()

    @Test
    fun depthZeroScansOnlySharedPage() = runBlocking {
        enqueueHtml(indexHtml())
        val result = PageCrawler(fetcher).crawl(startUrl(), 0)

        assertEquals(1, server.requestCount)
        assertEquals(1, result.pages.size)
        assertEquals("トップページ", result.bookTitle)
        assertEquals(listOf("トップ音声"), result.audioLinks.map { it.title })
        assertTrue(result.pages[0].url.endsWith("/index.html"))
        // 外部サイトや PDF は取得されない
        assertFalse(result.pages[0].url.contains("invalid"))
    }

    @Test
    fun depthOneFollowsSameSiteLinksInOrder() = runBlocking {
        enqueueHtml(indexHtml())
        enqueueHtml(pageHtml("ページ1", "p1.mp3", "1面の音声"))
        enqueueHtml(pageHtml("ページ2", "p2.mp3", "2面の音声"))

        val result = PageCrawler(fetcher).crawl(startUrl(), 1)

        assertEquals(3, server.requestCount)
        assertEquals(listOf("トップページ", "ページ1", "ページ2"), result.pages.map { it.title })
        assertEquals(listOf(0, 1, 1), result.pages.map { it.depth })
        assertEquals(listOf("トップ音声", "1面の音声", "2面の音声"), result.audioLinks.map { it.title })
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun depthTwoFollowsDeeperPages() = runBlocking {
        enqueueHtml(indexHtml())
        enqueueHtml(pageHtml("ページ1", "p1.mp3", "1面の音声", """<a href="/page3.html">ページ3</a>"""))
        enqueueHtml(pageHtml("ページ2", "p2.mp3", "2面の音声"))
        enqueueHtml(pageHtml("ページ3", "p3.mp3", "3面の音声"))

        val result = PageCrawler(fetcher).crawl(startUrl(), 2)

        assertEquals(4, server.requestCount)
        assertEquals(listOf("トップページ", "ページ1", "ページ2", "ページ3"), result.pages.map { it.title })
        assertEquals(listOf(0, 1, 1, 2), result.pages.map { it.depth })
        assertEquals(listOf("トップ音声", "1面の音声", "2面の音声", "3面の音声"), result.audioLinks.map { it.title })
    }

    @Test
    fun depthOneDoesNotFollowDepthTwoLinks() = runBlocking {
        enqueueHtml(indexHtml())
        enqueueHtml(pageHtml("ページ1", "p1.mp3", "1面の音声", """<a href="/page3.html">ページ3</a>"""))
        enqueueHtml(pageHtml("ページ2", "p2.mp3", "2面の音声"))

        val result = PageCrawler(fetcher).crawl(startUrl(), 1)

        assertEquals(3, server.requestCount)
        assertEquals(3, result.audioLinks.size)
    }

    @Test
    fun cyclicLinksAreVisitedOnce() = runBlocking {
        enqueueHtml(indexHtml())
        enqueueHtml(
            pageHtml(
                "ページ1", "p1.mp3", "1面の音声",
                """<a href="/index.html">トップへ</a><a href="/page1.html">自分自身</a><a href="/page2.html">ページ2</a>""",
            ),
        )
        enqueueHtml(pageHtml("ページ2", "p2.mp3", "2面の音声", """<a href="/page1.html">ページ1</a>"""))

        val result = PageCrawler(fetcher).crawl(startUrl(), 2)

        assertEquals(3, server.requestCount)
        assertEquals(3, result.pages.size)
    }

    @Test
    fun failedChildPageAddsWarningAndContinues() = runBlocking {
        enqueueHtml(indexHtml())
        enqueueHtml("Not Found", 404)
        enqueueHtml(pageHtml("ページ2", "p2.mp3", "2面の音声"))

        val result = PageCrawler(fetcher).crawl(startUrl(), 1)

        assertEquals(2, result.pages.size)
        assertEquals(listOf("トップ音声", "2面の音声"), result.audioLinks.map { it.title })
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings[0].contains("page1.html"))
    }

    @Test
    fun failedStartPageThrows() {
        enqueueHtml("Not Found", 404)
        try {
            runBlocking { PageCrawler(fetcher).crawl(startUrl(), 1) }
            fail("IOException が発生するはず")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("ページを取得できませんでした"))
        }
    }

    @Test
    fun pageLimitStopsCrawlingWithWarning() = runBlocking {
        enqueueHtml(
            """<html><head><title>トップ</title></head><body>
               <a href="/p1.html">1</a><a href="/p2.html">2</a><a href="/p3.html">3</a></body></html>""",
        )
        enqueueHtml(pageHtml("ページ1", "p1.mp3", "1面"))

        val result = PageCrawler(fetcher, maxPages = 2).crawl(startUrl(), 1)

        assertTrue(result.limitReached)
        assertEquals(2, result.pages.size)
        assertEquals(2, server.requestCount)
        assertTrue(result.warnings.any { it.contains("上限") })
    }

    @Test
    fun redirectUpdatesPageUrl() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(302).setHeader("Location", "/new/index.html"),
        )
        enqueueHtml("""<html><head><title>新ページ</title></head><body><a href="/audio/a.mp3">1面</a></body></html>""")

        val result = PageCrawler(fetcher).crawl(server.url("/old.html").toString(), 0)

        assertEquals(1, result.pages.size)
        assertTrue(result.pages[0].url.endsWith("/new/index.html"))
        assertEquals("新ページ", result.bookTitle)
        assertEquals(listOf("1面"), result.audioLinks.map { it.title })
        assertEquals(server.url("/audio/a.mp3").toString(), result.audioLinks[0].url)
    }

    @Test
    fun sharedAudioUrlIsTreatedAsSingleAudio() = runBlocking {
        val mp3Url = server.url("/voice/%E9%9F%B3%E5%A3%B0%E7%89%88.mp3").toString()
        val result = PageCrawler(fetcher).crawl(mp3Url, 2)

        assertEquals(0, server.requestCount)
        assertEquals(1, result.audioLinks.size)
        assertEquals("音声版", result.audioLinks[0].title)
        assertEquals(mp3Url, result.audioLinks[0].url)
        assertEquals("音声版", result.bookTitle)
        assertTrue(result.pages.isEmpty())
    }

    @Test
    fun shiftJisPageIsDecodedViaMetaCharset() = runBlocking {
        val html = """
            <html><head>
            <meta http-equiv="Content-Type" content="text/html; charset=Shift_JIS">
            <title>広報紙 音声版</title></head><body>
            <a href="/audio/voice.mp3">4月20日号</a></body></html>
        """.trimIndent()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody(okio.Buffer().write(html.toByteArray(charset("Shift_JIS")))),
        )
        val result = PageCrawler(fetcher).crawl(startUrl(), 0)

        assertEquals("広報紙 音声版", result.bookTitle)
        assertEquals(listOf("4月20日号"), result.audioLinks.map { it.title })
    }
}
