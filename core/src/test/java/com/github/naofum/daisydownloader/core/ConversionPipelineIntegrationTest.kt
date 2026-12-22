package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.crawl.AudioDownloader
import com.github.naofum.daisydownloader.core.crawl.OkHttpPageFetcher
import com.github.naofum.daisydownloader.core.crawl.PageCrawler
import com.github.naofum.daisydownloader.core.epub.EpubMetadata
import com.github.naofum.daisydownloader.core.epub.MultimediaChapter
import com.github.naofum.daisydownloader.core.epub.TextChapter
import com.github.naofum.daisydownloader.core.epub.WebEpubBuilder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

/**
 * MockWebServer で配信する小さなサイトを使い、探索 → ダウンロード → EPUB 作成を一気通貫で検証する。
 */
class ConversionPipelineIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    private val mp3A = Mp3DurationTest.syntheticMp3(20)
    private val mp3B = Mp3DurationTest.syntheticMp3(30)
    private val mp3C = Mp3DurationTest.syntheticMp3(25)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/index.html" -> htmlResponse(INDEX_HTML)
                    "/page2.html" -> htmlResponse(PAGE2_HTML)
                    "/noaudio.html" -> htmlResponse(NO_AUDIO_HTML)
                    "/audio/voice1.mp3" -> mp3Response(mp3A)
                    "/audio/voice2.mp3" -> mp3Response(mp3B)
                    "/audio/voice3.mp3" -> mp3Response(mp3C)
                    else -> MockResponse().setResponseCode(404).setBody("not found")
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun htmlResponse(html: String): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html; charset=UTF-8").setBody(html)

    private fun mp3Response(bytes: ByteArray): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg").setBody(Buffer().write(bytes))

    private fun readZip(file: File): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        ZipInputStream(file.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                result[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }
        return result
    }

    @Test
    fun multimediaPipelineFromCrawlToEpub(): Unit = runBlocking {
        val startUrl = server.url("/index.html").toString()
        val crawl = PageCrawler(OkHttpPageFetcher()).crawl(startUrl, depth = 1)

        assertEquals(listOf("トップページ", "5月号のページ"), crawl.pages.map { it.title })
        assertEquals(4, crawl.audioLinks.size)

        val audioDir = Files.createTempDirectory("pipeline-audio").toFile()
        val download = AudioDownloader(maxRetries = 0, retryDelayMillis = 1).downloadAll(crawl.audioLinks, audioDir)
        assertEquals(3, download.downloaded.size)
        assertEquals(1, download.failed.size)
        assertEquals("見つからない音声", download.failed[0].link.title)

        val chapters = download.downloaded.map { MultimediaChapter(it.link.title, it.file) }
        val output = File(tempFolder.root, "multimedia.epub")
        WebEpubBuilder().buildMultimediaEpub(
            EpubMetadata(title = crawl.bookTitle, sourceUrl = crawl.startUrl, date = "2026-12-22"),
            chapters,
            output,
        )

        val entries = readZip(output)
        assertTrue(entries.containsKey("mimetype"))
        assertTrue(entries.containsKey("OEBPS/audio/audio_0001.mp3"))
        assertTrue(entries.containsKey("OEBPS/audio/audio_0002.mp3"))
        assertTrue(entries.containsKey("OEBPS/audio/audio_0003.mp3"))
        assertTrue(entries.containsKey("OEBPS/smil/chapter_0003.smil"))
        assertFalse(entries.containsKey("OEBPS/audio/audio_0004.mp3"))
        assertEquals("mimetype", entries.keys.first())

        val opf = String(entries.getValue("OEBPS/content.opf"), Charsets.UTF_8)
        assertTrue(opf.contains("media-overlay=\"smil_0001\""))
        assertTrue(opf.contains("media-overlay=\"smil_0003\""))
        assertTrue(opf.contains("media:duration"))
        assertTrue(opf.contains(">${crawl.bookTitle}<"))

        val chapter2 = String(entries.getValue("OEBPS/chapter_0002.xhtml"), Charsets.UTF_8)
        assertTrue(chapter2.contains("2面 暮らし"))
        assertTrue(chapter2.contains("id=\"s002_0001\""))
        val smil2 = String(entries.getValue("OEBPS/smil/chapter_0002.smil"), Charsets.UTF_8)
        assertTrue(smil2.contains("../audio/audio_0002.mp3"))
        assertTrue(smil2.contains("clipEnd=\"0.784s\""))
        val nav = String(entries.getValue("OEBPS/nav.xhtml"), Charsets.UTF_8)
        assertTrue(nav.contains("5月号 1面 市政だより"))

        audioDir.deleteRecursively()
    }

    @Test
    fun textOnlyPipelineFromCrawlToEpub(): Unit = runBlocking {
        val startUrl = server.url("/index.html").toString()
        val crawl = PageCrawler(OkHttpPageFetcher()).crawl(startUrl, depth = 1)

        val chapters = crawl.pages.mapNotNull { page ->
            if (page.blocks.isEmpty()) null else TextChapter(page.title, page.blocks)
        }
        assertEquals(2, chapters.size)

        val output = File(tempFolder.root, "text.epub")
        WebEpubBuilder().buildTextOnlyEpub(
            EpubMetadata(title = crawl.bookTitle, sourceUrl = crawl.startUrl, date = "2026-12-22"),
            chapters,
            output,
        )

        val entries = readZip(output)
        assertTrue(entries.keys.none { it.contains("smil") || it.contains("audio") })
        val opf = String(entries.getValue("OEBPS/content.opf"), Charsets.UTF_8)
        assertFalse(opf.contains("media-overlay"))
        assertFalse(opf.contains("media:duration"))
        assertTrue(entries.containsKey("OEBPS/chapter_0001.xhtml"))
        assertTrue(entries.containsKey("OEBPS/chapter_0002.xhtml"))

        val chapter1 = String(entries.getValue("OEBPS/chapter_0001.xhtml"), Charsets.UTF_8)
        assertTrue(chapter1.contains("<h2 id=\"s001_0001\">トップページ</h2>"))
        assertTrue(chapter1.contains("<ruby>市報<rt>しほう</rt></ruby>"))
        assertTrue(chapter1.contains("・5月号のページ"))
        // サイト共通部分（ヘッダ・ナビ・フッタ）の文字は含まれない
        assertFalse(chapter1.contains("グローバルナビ"))
        assertFalse(chapter1.contains("フッター"))
    }

    companion object {
        private val INDEX_HTML = """
            <html><head><title>トップページ</title></head><body>
            <header><a href="/">サイトトップ</a></header>
            <nav><ul><li>グローバルナビ</li></ul></nav>
            <div id="content">
            <h1>トップページ</h1>
            <p>今月の<ruby>市報<rp>(</rp><rt>しほう</rt><rp>)</rp></ruby>です。</p>
            <table>
              <tr><td>1面 特集</td><td><a href="audio/voice1.mp3">MP3（2.3MB）</a></td></tr>
              <tr><td>2面 暮らし</td><td><a href="audio/voice2.mp3">MP3（1.8MB）</a></td></tr>
              <tr><td>見つからない音声</td><td><a href="audio/missing.mp3">MP3（0.5MB）</a></td></tr>
            </table>
            <ul><li><a href="page2.html">5月号のページ</a></li></ul>
            </div>
            <footer>フッター</footer>
            </body></html>
        """.trimIndent()

        private val PAGE2_HTML = """
            <html><head><title>5月号のページ</title></head><body>
            <main>
            <h1>5月号のページ</h1>
            <p>5月号の本文です。</p>
            <p><a href="audio/voice3.mp3">5月号 1面 市政だより</a></p>
            </main>
            </body></html>
        """.trimIndent()

        private val NO_AUDIO_HTML = """
            <html><head><title>音声のないページ</title></head><body>
            <main><h1>音声のないページ</h1><p>音声はありません。</p></main>
            </body></html>
        """.trimIndent()
    }
}
