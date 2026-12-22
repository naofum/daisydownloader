package com.github.naofum.daisydownloader

import com.github.naofum.daisydownloader.core.crawl.CrawlResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversionCoordinatorTest {

    private fun crawlResult(): CrawlResult = CrawlResult(
        startUrl = "https://example.com/voice/",
        bookTitle = "音声版",
        pages = emptyList(),
        audioLinks = emptyList(),
        warnings = emptyList(),
    )

    @Test
    fun initialStateIsIdle() {
        val coordinator = ConversionCoordinator()
        assertEquals(ConversionState.Idle, coordinator.state.value)
        assertFalse(coordinator.isJobActive())
        assertNull(coordinator.cachedCrawl)
        assertNull(coordinator.activeRequest)
    }

    @Test
    fun activeStatesAreDetected() {
        val coordinator = ConversionCoordinator()
        coordinator.updateState(ConversionState.Scanning())
        assertTrue(coordinator.isJobActive())
        coordinator.updateState(ConversionState.Downloading(1, 3, 0.3f))
        assertTrue(coordinator.isJobActive())
        coordinator.updateState(ConversionState.Building(EpubFormat.MULTIMEDIA))
        assertTrue(coordinator.isJobActive())
        coordinator.updateState(ConversionState.Saving(EpubFormat.TEXT_ONLY))
        assertTrue(coordinator.isJobActive())
        coordinator.updateState(ConversionState.AwaitingAudioDecision(ConversionRequest("https://example.com", EpubFormat.MULTIMEDIA, 1)))
        assertFalse(coordinator.isJobActive())
        coordinator.updateState(ConversionState.Failed("エラー"))
        assertFalse(coordinator.isJobActive())
    }

    @Test
    fun rememberScanIsReusedUntilReset() {
        val coordinator = ConversionCoordinator()
        val request = ConversionRequest("https://example.com/voice/", EpubFormat.MULTIMEDIA, 2)
        val crawl = crawlResult()

        coordinator.updateState(ConversionState.Scanning(1, 0))
        coordinator.rememberScan(request, crawl)

        assertSame(request, coordinator.activeRequest)
        assertSame(crawl, coordinator.cachedCrawl)
        assertEquals(ConversionState.Scanning(1, 0), coordinator.state.value)

        // 音声 0 件の判断待ちになってもキャッシュは保持される
        coordinator.updateState(ConversionState.AwaitingAudioDecision(request))
        assertSame(crawl, coordinator.cachedCrawl)

        coordinator.reset()
        assertEquals(ConversionState.Idle, coordinator.state.value)
        assertNull(coordinator.cachedCrawl)
        assertNull(coordinator.activeRequest)
    }

    @Test
    fun beginRequestClearsPreviousCrawl() {
        val coordinator = ConversionCoordinator()
        val oldRequest = ConversionRequest("https://example.com/old", EpubFormat.MULTIMEDIA, 0)
        coordinator.rememberScan(oldRequest, crawlResult())

        val newRequest = ConversionRequest("https://example.com/new", EpubFormat.TEXT_ONLY, 1)
        coordinator.beginRequest(newRequest)

        assertSame(newRequest, coordinator.activeRequest)
        assertNull(coordinator.cachedCrawl)
    }
}
