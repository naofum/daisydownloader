package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.crawl.UrlUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlUtilsTest {

    @Test
    fun audioUrlDetection() {
        assertTrue(UrlUtils.isAudioUrl("https://example.com/audio/voice.mp3"))
        assertTrue(UrlUtils.isAudioUrl("https://example.com/audio/VOICE.MP3?dl=1"))
        assertTrue(UrlUtils.isAudioUrl("https://example.com/audio/voice.mp3#page=2"))
        assertFalse(UrlUtils.isAudioUrl("https://example.com/audio/voice.m4a"))
        assertFalse(UrlUtils.isAudioUrl("https://example.com/audio/index.html"))
        assertFalse(UrlUtils.isAudioUrl("https://example.com/audio/"))
        assertFalse(UrlUtils.isAudioUrl("https://example.com/mp3"))
    }

    @Test
    fun extensionExtraction() {
        assertEquals("html", UrlUtils.pathExtension("https://example.com/a/b/index.html?x=1#top"))
        assertNull(UrlUtils.pathExtension("https://example.com/a/b/"))
        assertNull(UrlUtils.pathExtension("https://example.com"))
        assertNull(UrlUtils.pathExtension("https://example.com/a.b/c"))
    }

    @Test
    fun candidatePageUrl() {
        assertTrue(UrlUtils.isCandidatePageUrl("https://example.com/voice/"))
        assertTrue(UrlUtils.isCandidatePageUrl("https://example.com/voice/index.html"))
        assertTrue(UrlUtils.isCandidatePageUrl("https://example.com/voice/page.php?id=3"))
        assertFalse(UrlUtils.isCandidatePageUrl("https://example.com/voice/a.mp3"))
        assertFalse(UrlUtils.isCandidatePageUrl("https://example.com/img/a.jpg"))
        assertFalse(UrlUtils.isCandidatePageUrl("https://example.com/doc/a.pdf"))
        assertFalse(UrlUtils.isCandidatePageUrl("https://example.com/js/app.js"))
        assertFalse(UrlUtils.isCandidatePageUrl("mailto:a@example.com"))
        assertFalse(UrlUtils.isCandidatePageUrl("javascript:void(0)"))
    }

    @Test
    fun sameSiteAllowsSameHostAndSubdomainsOnly() {
        assertTrue(UrlUtils.sameSite("www.city.ota.tokyo.jp", "www.city.ota.tokyo.jp"))
        assertTrue(UrlUtils.sameSite("city.ota.tokyo.jp", "www.city.ota.tokyo.jp"))
        assertTrue(UrlUtils.sameSite("www.city.ota.tokyo.jp", "city.ota.tokyo.jp"))
        assertTrue(UrlUtils.sameSite("WWW.Example.COM", "example.com"))
        assertFalse(UrlUtils.sameSite("www.city.ota.tokyo.jp", "www.city.suginami.tokyo.jp"))
        assertFalse(UrlUtils.sameSite("www.city.ota.tokyo.jp", "ota.tokyo.jp.evil.com"))
        assertFalse(UrlUtils.sameSite("example.com", "example.org"))
    }

    @Test
    fun normalizeRemovesFragmentAndInvalid() {
        assertEquals("https://example.com/a.html", UrlUtils.normalizePageUrl("https://example.com/a.html#section"))
        assertEquals("https://example.com/", UrlUtils.normalizePageUrl("https://example.com"))
        assertEquals("https://example.com/a.html?x=1", UrlUtils.normalizePageUrl("https://example.com/a.html?x=1#s"))
        assertNull(UrlUtils.normalizePageUrl("ftp://example.com/a.html"))
        assertNull(UrlUtils.normalizePageUrl("not a url"))
    }

    @Test
    fun fileNameHelpers() {
        assertEquals("voice.mp3", UrlUtils.fileNameOf("https://example.com/a/voice.mp3?x=1#top"))
        assertEquals("音声版.mp3", UrlUtils.fileNameOf("https://example.com/a/%E9%9F%B3%E5%A3%B0%E7%89%88.mp3"))
        assertEquals("voice_01", UrlUtils.baseNameOf("https://example.com/a/voice_01.mp3?x=1"))
        assertEquals("audio", UrlUtils.baseNameOf("https://example.com/a/"))
        assertEquals("a+b", UrlUtils.baseNameOf("https://example.com/a/a+b.mp3"))
    }

    @Test
    fun audioKeyKeepsQuery() {
        assertEquals("https://example.com/get?id=1", UrlUtils.audioKey("https://example.com/get?id=1#frag"))
        assertEquals("https://example.com/a.mp3", UrlUtils.audioKey("https://example.com/a.mp3"))
    }
}
