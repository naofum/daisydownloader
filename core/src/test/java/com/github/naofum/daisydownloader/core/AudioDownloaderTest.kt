package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.crawl.AudioDownloader
import com.github.naofum.daisydownloader.core.crawl.AudioLink
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class AudioDownloaderTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun audioBytes(size: Int): ByteArray = ByteArray(size) { (it % 251).toByte() }

    private fun audioResponse(bytes: ByteArray): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg").setBody(Buffer().write(bytes))

    @Test
    fun downloadsSuccessesAndSkipsFailures(): Unit = runBlocking {
        val okBytes = audioBytes(32_000)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/ok.mp3" -> audioResponse(okBytes)
                "/missing.mp3" -> MockResponse().setResponseCode(404).setBody("not found")
                "/html.mp3" -> MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html").setBody("<html>error</html>")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val links = listOf(
            AudioLink("成功", server.url("/ok.mp3").toString(), server.url("/").toString()),
            AudioLink("見つからない", server.url("/missing.mp3").toString(), server.url("/").toString()),
            AudioLink("HTML応答", server.url("/html.mp3").toString(), server.url("/").toString()),
        )
        val workDir = Files.createTempDirectory("audio-test").toFile()
        val audioDir = File(workDir, "audio")
        val progress = ArrayList<Triple<Int, Int, Float>>()

        val downloader = AudioDownloader(maxRetries = 0, retryDelayMillis = 1)
        val result = downloader.downloadAll(links, audioDir) { completed, total, fraction ->
            synchronized(progress) { progress += Triple(completed, total, fraction) }
        }

        assertEquals(1, result.downloaded.size)
        assertEquals("成功", result.downloaded[0].link.title)
        assertEquals(okBytes.size.toLong(), result.downloaded[0].bytes)
        assertArrayEquals(okBytes, result.downloaded[0].file.readBytes())

        assertEquals(2, result.failed.size)
        assertEquals(setOf("見つからない", "HTML応答"), result.failed.map { it.link.title }.toSet())
        val htmlFailure = result.failed.first { it.link.title == "HTML応答" }
        assertTrue(htmlFailure.reason.contains("音声ファイルではない"))

        assertTrue(progress.isNotEmpty())
        val last = progress.last()
        assertEquals(3, last.first)
        assertEquals(3, last.second)
        assertEquals(1.0f, last.third, 0.001f)

        val leftovers = audioDir.listFiles()?.filter { it.name.endsWith(".part") } ?: emptyList()
        assertTrue(leftovers.isEmpty())
        workDir.deleteRecursively()
    }

    @Test
    fun retriesAndSucceeds(): Unit = runBlocking {
        val bytes = audioBytes(1024)
        val calls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (calls.incrementAndGet() == 1) {
                    MockResponse().setResponseCode(500).setBody("temporary error")
                } else {
                    audioResponse(bytes)
                }
            }
        }
        val workDir = Files.createTempDirectory("audio-retry").toFile()
        val downloader = AudioDownloader(maxRetries = 2, retryDelayMillis = 10)
        val links = listOf(AudioLink("リトライ", server.url("/retry.mp3").toString(), server.url("/").toString()))

        val result = downloader.downloadAll(links, File(workDir, "audio"))

        assertEquals(2, calls.get())
        assertEquals(1, result.downloaded.size)
        assertTrue(result.failed.isEmpty())
        assertArrayEquals(bytes, result.downloaded[0].file.readBytes())
        workDir.deleteRecursively()
    }

    @Test
    fun emptyResponseIsFailure(): Unit = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg").setBody("")
        }
        val workDir = Files.createTempDirectory("audio-empty").toFile()
        val downloader = AudioDownloader(maxRetries = 0, retryDelayMillis = 1)
        val links = listOf(AudioLink("空", server.url("/empty.mp3").toString(), server.url("/").toString()))

        val result = downloader.downloadAll(links, File(workDir, "audio"))

        assertTrue(result.downloaded.isEmpty())
        assertEquals(1, result.failed.size)
        assertFalse(File(workDir, "audio/source_0001.mp3").exists())
        workDir.deleteRecursively()
    }

    @Test
    fun emptyLinkListReturnsEmptyResult(): Unit = runBlocking {
        val workDir = Files.createTempDirectory("audio-none").toFile()
        val result = AudioDownloader().downloadAll(emptyList(), File(workDir, "audio"))
        assertTrue(result.downloaded.isEmpty())
        assertTrue(result.failed.isEmpty())
        workDir.deleteRecursively()
    }
}
