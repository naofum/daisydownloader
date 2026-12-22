package com.github.naofum.daisydownloader

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class EpubStoreTest {

    private val fixedDate: java.util.Date =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse("2026-12-22 12:34:56")!!

    @Test
    fun keepsNormalTitle() {
        assertEquals(
            "市報こだいら 音声版 4月号.epub",
            EpubStore.buildFileName("市報こだいら 音声版 4月号", fixedDate),
        )
    }

    @Test
    fun replacesInvalidCharacters() {
        assertEquals("a b c d.epub", EpubStore.buildFileName("a/b:c?d", fixedDate))
        assertEquals("a b.epub", EpubStore.buildFileName("a\\b", fixedDate))
        assertEquals("a b.epub", EpubStore.buildFileName("a\u0001b", fixedDate))
        assertEquals("a b.epub", EpubStore.buildFileName("a\"<>|b", fixedDate))
    }

    @Test
    fun collapsesWhitespaceAndTrims() {
        assertEquals("音声版 4月号.epub", EpubStore.buildFileName("  音声版 \n\t 4月号　 ", fixedDate))
        assertEquals("タイトル.epub", EpubStore.buildFileName("タイトル...", fixedDate))
    }

    @Test
    fun truncatesLongTitleTo80Characters() {
        val name = EpubStore.buildFileName("あ".repeat(100), fixedDate)
        assertEquals("あ".repeat(80) + ".epub", name)
    }

    @Test
    fun emptyTitleUsesTimestamp() {
        assertEquals("book_20261222_123456.epub", EpubStore.buildFileName("   ", fixedDate))
        assertEquals("book_20261222_123456.epub", EpubStore.buildFileName("///", fixedDate))
    }
}
