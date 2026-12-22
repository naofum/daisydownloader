package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.share.SharedTextParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedTextParserTest {

    @Test
    fun plainUrl() {
        assertEquals("https://example.com/voice/index.html", SharedTextParser.extractUrl("https://example.com/voice/index.html"))
    }

    @Test
    fun titleAndUrlInPlainText() {
        val text = "市報こだいら 音声版\nhttps://www.city.kodaira.tokyo.jp/shihou/voice.html"
        assertEquals("https://www.city.kodaira.tokyo.jp/shihou/voice.html", SharedTextParser.extractUrl(text))
    }

    @Test
    fun chromeShareStyleTextWithSubject() {
        val text = "https://www.city.ota.tokyo.jp/kuho/onsei/voice.html"
        assertEquals("https://www.city.ota.tokyo.jp/kuho/onsei/voice.html", SharedTextParser.extractUrl(text, subject = "おおた区報 音声版"))
    }

    @Test
    fun stripsTrailingJapanesePunctuation() {
        assertEquals("https://example.com/a.html", SharedTextParser.extractUrl("音声版はこちら https://example.com/a.html。"))
        assertEquals("https://example.com/a.html", SharedTextParser.extractUrl("（https://example.com/a.html）"))
    }

    @Test
    fun keepsBalancedParenthesesInUrl() {
        assertEquals("https://example.com/a(1).html", SharedTextParser.extractUrl("https://example.com/a(1).html"))
        assertEquals("https://example.com/a(1)", SharedTextParser.extractUrl("(https://example.com/a(1))"))
    }

    @Test
    fun htmlWithFirstAnchor() {
        val html = "<p><a href=\"/top.html\">トップ</a> <a href=\"https://example.com/voice.html\">音声</a></p>"
        // 相対 URL は対象外、最初の http(s) 絶対 URL を返す
        assertEquals("https://example.com/voice.html", SharedTextParser.extractUrl(html, html = html))
    }

    @Test
    fun htmlOnly() {
        val html = "<a class=\"x\" href=\"https://example.com/voice/index.html\">音声版</a>"
        assertEquals("https://example.com/voice/index.html", SharedTextParser.extractUrl(null, html = html))
    }

    @Test
    fun noUrlReturnsNull() {
        assertNull(SharedTextParser.extractUrl("音声版のページです"))
        assertNull(SharedTextParser.extractUrl(null, null, "タイトルのみ"))
        assertNull(SharedTextParser.extractUrl("ftp://example.com/a.mp3"))
        assertNull(SharedTextParser.extractUrl("mailto:someone@example.com"))
        assertNull(SharedTextParser.extractUrl(""))
    }

    @Test
    fun urlInSubjectIsFallback() {
        assertEquals("https://example.com/a.html", SharedTextParser.extractUrl("タイトルのみ", subject = "https://example.com/a.html"))
    }

    @Test
    fun picksFirstOfMultipleUrls() {
        val text = "https://example.com/first.html と https://example.com/second.html"
        assertEquals("https://example.com/first.html", SharedTextParser.extractUrl(text))
    }
}
