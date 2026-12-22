package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.crawl.TextBlock
import com.github.naofum.daisydownloader.core.epub.EpubMetadata
import com.github.naofum.daisydownloader.core.epub.MultimediaChapter
import com.github.naofum.daisydownloader.core.epub.TextChapter
import com.github.naofum.daisydownloader.core.epub.WebEpubBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class WebEpubBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val builder = WebEpubBuilder()

    private data class ZipEntryData(val name: String, val method: Int, val data: ByteArray)

    private fun readEntries(file: File): List<ZipEntryData> {
        val list = ArrayList<ZipEntryData>()
        ZipInputStream(file.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                list += ZipEntryData(entry.name, entry.method, zis.readBytes())
                zis.closeEntry()
            }
        }
        return list
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun Document.elements(localName: String): List<Element> {
        val nodes = getElementsByTagNameNS("*", localName)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Document.element(localName: String): Element = elements(localName).first()

    private fun Element.element(localName: String): Element {
        val nodes = getElementsByTagNameNS("*", localName)
        return nodes.item(0) as Element
    }

    private fun metadata(): EpubMetadata = EpubMetadata(
        title = "市報こだいら 音声版 4月号",
        sourceUrl = "https://example.com/voice/index.html",
        identifier = "11111111-2222-3333-4444-555555555555",
        date = "2026-12-22",
    )

    // ------------------------------------------------------------------
    // 音声つきマルチメディア EPUB
    // ------------------------------------------------------------------

    @Test
    fun multimediaEpubStructure() {
        val mp3a = Mp3DurationTest.syntheticMp3(10)
        val mp3b = Mp3DurationTest.syntheticMp3(5)
        val fileA = tempFolder.newFile("a.mp3").apply { writeBytes(mp3a) }
        val fileB = tempFolder.newFile("b.mp3").apply { writeBytes(mp3b) }
        val output = File(tempFolder.root, "out/multimedia.epub")

        builder.buildMultimediaEpub(
            metadata(),
            listOf(
                MultimediaChapter("1面 市報こだいら 4月号", fileA),
                MultimediaChapter("2面 市政だより", fileB),
            ),
            output,
        )

        val entries = readEntries(output)
        // mimetype が先頭・無圧縮
        assertEquals("mimetype", entries[0].name)
        assertEquals(ZipEntry.STORED, entries[0].method)
        assertEquals("application/epub+zip", String(entries[0].data, Charsets.US_ASCII))

        val byName = entries.associateBy { it.name }
        assertTrue(byName.containsKey("META-INF/container.xml"))
        assertTrue(byName.containsKey("OEBPS/content.opf"))
        assertTrue(byName.containsKey("OEBPS/nav.xhtml"))
        assertTrue(byName.containsKey("OEBPS/toc.ncx"))
        assertTrue(byName.containsKey("OEBPS/css/style.css"))
        assertTrue(byName.containsKey("OEBPS/chapter_0001.xhtml"))
        assertTrue(byName.containsKey("OEBPS/chapter_0002.xhtml"))
        assertTrue(byName.containsKey("OEBPS/smil/chapter_0001.smil"))
        assertTrue(byName.containsKey("OEBPS/smil/chapter_0002.smil"))
        assertTrue(byName.containsKey("OEBPS/audio/audio_0001.mp3"))
        assertTrue(byName.containsKey("OEBPS/audio/audio_0002.mp3"))
        assertArrayEquals(mp3a, byName.getValue("OEBPS/audio/audio_0001.mp3").data)
        assertArrayEquals(mp3b, byName.getValue("OEBPS/audio/audio_0002.mp3").data)

        // container.xml
        val container = parseXml(byName.getValue("META-INF/container.xml").data)
        val rootfile = container.element("rootfile")
        assertEquals("OEBPS/content.opf", rootfile.getAttribute("full-path"))

        // OPF
        val opfBytes = byName.getValue("OEBPS/content.opf").data
        val opfText = String(opfBytes, Charsets.UTF_8)
        val opf = parseXml(opfBytes)
        assertEquals("3.0", opf.documentElement.getAttribute("version"))

        val itemsById = opf.elements("item").associateBy { it.getAttribute("id") }
        val chapter1 = itemsById.getValue("chapter_0001")
        assertEquals("chapter_0001.xhtml", chapter1.getAttribute("href"))
        assertEquals("application/xhtml+xml", chapter1.getAttribute("media-type"))
        assertEquals("smil_0001", chapter1.getAttribute("media-overlay"))
        assertEquals("smil/chapter_0001.smil", itemsById.getValue("smil_0001").getAttribute("href"))
        assertEquals("application/smil+xml", itemsById.getValue("smil_0001").getAttribute("media-type"))
        assertEquals("audio/audio_0001.mp3", itemsById.getValue("audio_0001").getAttribute("href"))
        assertEquals("audio/mpeg", itemsById.getValue("audio_0001").getAttribute("media-type"))
        assertEquals("nav", itemsById.getValue("nav").getAttribute("properties"))
        assertEquals("nav.xhtml", itemsById.getValue("nav").getAttribute("href"))

        val spineItemRefs = opf.elements("itemref")
        assertEquals(2, spineItemRefs.size)
        assertEquals("chapter_0001", spineItemRefs[0].getAttribute("idref"))
        assertEquals("chapter_0002", spineItemRefs[1].getAttribute("idref"))

        // metadata
        assertTrue(opfText.contains(">市報こだいら 音声版 4月号<"))
        assertTrue(opfText.contains("urn:uuid:11111111-2222-3333-4444-555555555555"))
        assertTrue(opfText.contains(">ja<"))
        assertTrue(opfText.contains("dc:source"))
        assertTrue(opfText.contains("https://example.com/voice/index.html"))
        assertTrue(opfText.contains("2026-12-22"))
        assertEquals("市報こだいら 音声版 4月号", opf.element("title").textContent)
        assertEquals("ja", opf.element("language").textContent)
        assertEquals("https://example.com/voice/index.html", opf.element("source").textContent)

        // media:duration は metadata 内にある
        val metadataElement = opf.element("metadata")
        val metadataChildren = (0 until metadataElement.childNodes.length)
            .map { metadataElement.childNodes.item(it) }
            .filterIsInstance<Element>()
        val durations = HashMap<String, String>()
        var totalDuration: String? = null
        for (meta in metadataChildren.filter { it.localName == "meta" && it.getAttribute("property") == "media:duration" }) {
            if (meta.getAttribute("refines").isEmpty()) {
                totalDuration = meta.textContent
            } else {
                durations[meta.getAttribute("refines")] = meta.textContent
            }
        }
        assertNotNull(totalDuration)
        assertTrue(totalDuration!!.matches(Regex("\\d+:\\d{2}:\\d{2}\\.\\d{3}")))
        assertEquals(setOf("#chapter_0001", "#chapter_0002"), durations.keys)
        assertTrue(durations.getValue("#chapter_0001").startsWith("0:00:00.26"))

        // SMIL
        val smil = parseXml(byName.getValue("OEBPS/smil/chapter_0001.smil").data)
        val seq = smil.element("seq")
        assertEquals("../chapter_0001.xhtml", seq.getAttribute("epub:textref"))
        val par = smil.element("par")
        val text = par.element("text")
        assertEquals("../chapter_0001.xhtml#s001_0001", text.getAttribute("src"))
        val audio = par.element("audio")
        assertEquals("../audio/audio_0001.mp3", audio.getAttribute("src"))
        assertEquals("0.000s", audio.getAttribute("clipBegin"))
        val clipEnd = audio.getAttribute("clipEnd")
        assertTrue(clipEnd.endsWith("s"))
        val clipSeconds = clipEnd.dropLast(1).toDouble()
        assertTrue("clipEnd=$clipSeconds", clipSeconds in 0.20..0.35)

        // 章 XHTML
        val chapter1Doc = parseXml(byName.getValue("OEBPS/chapter_0001.xhtml").data)
        val spans = chapter1Doc.elements("span")
        assertEquals(1, spans.size)
        assertEquals("s001_0001", spans[0].getAttribute("id"))
        assertEquals("1面 市報こだいら 4月号", spans[0].textContent)

        // nav
        val navText = String(byName.getValue("OEBPS/nav.xhtml").data, Charsets.UTF_8)
        val nav = parseXml(byName.getValue("OEBPS/nav.xhtml").data)
        val navElement = nav.element("nav")
        assertEquals("toc", navElement.getAttribute("epub:type"))
        assertTrue(navText.contains("href=\"chapter_0001.xhtml\""))
        assertTrue(navText.contains("href=\"chapter_0002.xhtml\""))
        assertTrue(navText.contains("1面 市報こだいら 4月号"))
        assertTrue(navText.contains("2面 市政だより"))
    }

    @Test
    fun multimediaEpubWithoutDurationOmitsClipAttributes() {
        val emptyMp3 = tempFolder.newFile("empty.mp3")
        val output = File(tempFolder.root, "noduration.epub")
        builder.buildMultimediaEpub(
            metadata(),
            listOf(MultimediaChapter("タイトル", emptyMp3)),
            output,
        )
        val byName = readEntries(output).associateBy { it.name }
        val smil = parseXml(byName.getValue("OEBPS/smil/chapter_0001.smil").data)
        val audio = smil.element("audio")
        assertFalse(audio.hasAttribute("clipBegin"))
        assertFalse(audio.hasAttribute("clipEnd"))
    }

    @Test(expected = java.io.IOException::class)
    fun multimediaEpubRejectsEmptyChapters() {
        builder.buildMultimediaEpub(metadata(), emptyList(), File(tempFolder.root, "empty.epub"))
    }

    @Test
    fun multimediaTitlesFallbackWhenBlank() {
        val mp3 = tempFolder.newFile("x.mp3").apply { writeBytes(Mp3DurationTest.syntheticMp3(2)) }
        val output = File(tempFolder.root, "fallback.epub")
        builder.buildMultimediaEpub(metadata(), listOf(MultimediaChapter("   ", mp3)), output)
        val byName = readEntries(output).associateBy { it.name }
        val chapter = parseXml(byName.getValue("OEBPS/chapter_0001.xhtml").data)
        assertEquals("音声1", chapter.element("h2").textContent)
    }

    // ------------------------------------------------------------------
    // テキストのみ EPUB
    // ------------------------------------------------------------------

    @Test
    fun textOnlyEpubStructure() {
        val output = File(tempFolder.root, "text.epub")
        builder.buildTextOnlyEpub(
            metadata(),
            listOf(
                TextChapter(
                    "音声版 4月号",
                    listOf(
                        TextBlock.Heading(2, "音声版 4月号"),
                        TextBlock.Paragraph("<ruby>漢字<rt>かんじ</rt></ruby>の本文です。", "漢字の本文です。"),
                        TextBlock.Paragraph("二番目の段落", "二番目の段落"),
                    ),
                ),
                TextChapter(
                    "5月号",
                    listOf(
                        TextBlock.Heading(3, "小見出し"),
                        TextBlock.Paragraph("5月の本文", "5月の本文"),
                    ),
                ),
            ),
            output,
        )

        val entries = readEntries(output)
        assertEquals("mimetype", entries[0].name)
        assertEquals(ZipEntry.STORED, entries[0].method)
        assertEquals("application/epub+zip", String(entries[0].data, Charsets.US_ASCII))

        val byName = entries.associateBy { it.name }
        assertEquals(entries.size, entries.map { it.name }.toSet().size)
        assertTrue(byName.containsKey("META-INF/container.xml"))
        assertTrue(byName.containsKey("OEBPS/content.opf"))
        assertTrue(byName.containsKey("OEBPS/nav.xhtml"))
        assertTrue(byName.containsKey("OEBPS/toc.ncx"))
        assertTrue(byName.containsKey("OEBPS/css/style.css"))
        assertTrue(byName.containsKey("OEBPS/chapter_0001.xhtml"))
        assertTrue(byName.containsKey("OEBPS/chapter_0002.xhtml"))
        assertTrue(entries.none { it.name.contains("smil") || it.name.contains("audio") || it.name.endsWith(".mp3") })

        val opfText = String(byName.getValue("OEBPS/content.opf").data, Charsets.UTF_8)
        val opf = parseXml(byName.getValue("OEBPS/content.opf").data)
        assertEquals("3.0", opf.documentElement.getAttribute("version"))
        assertFalse(opfText.contains("media-overlay"))
        assertFalse(opfText.contains("media:duration"))
        assertFalse(opfText.contains("application/smil+xml"))
        assertFalse(opfText.contains("audio/mpeg"))
        assertTrue(opfText.contains(">市報こだいら 音声版 4月号<"))

        val spineRefs = opf.elements("itemref")
        assertEquals(2, spineRefs.size)
        assertEquals("chapter_0001", spineRefs[0].getAttribute("idref"))
        assertEquals("chapter_0002", spineRefs[1].getAttribute("idref"))

        // 1 章目: 先頭の重複見出しはスキップされ、id 付き h2 + p + p になる
        val chapter1Bytes = byName.getValue("OEBPS/chapter_0001.xhtml").data
        val chapter1Text = String(chapter1Bytes, Charsets.UTF_8)
        val chapter1 = parseXml(chapter1Bytes)
        val headings = chapter1.elements("h2")
        assertEquals(1, headings.size)
        assertEquals("s001_0001", headings[0].getAttribute("id"))
        assertEquals("音声版 4月号", headings[0].textContent)
        val paragraphs = chapter1.elements("p")
        assertEquals(2, paragraphs.size)
        assertEquals("s001_0002", paragraphs[0].getAttribute("id"))
        assertEquals("s001_0003", paragraphs[1].getAttribute("id"))
        assertTrue(chapter1Text.contains("<ruby>漢字<rt>かんじ</rt></ruby>の本文です。"))

        // 2 章目: 章タイトルと異なる見出しはそのまま残る
        val chapter2 = parseXml(byName.getValue("OEBPS/chapter_0002.xhtml").data)
        val h2 = chapter2.element("h2")
        assertEquals("s002_0001", h2.getAttribute("id"))
        assertEquals("5月号", h2.textContent)
        val h3 = chapter2.element("h3")
        assertEquals("s002_0002", h3.getAttribute("id"))
        assertEquals("小見出し", h3.textContent)
        val p2 = chapter2.element("p")
        assertEquals("s002_0003", p2.getAttribute("id"))
        assertEquals("5月の本文", p2.textContent)

        // nav に音声・SMIL への参照が無い
        val navText = String(byName.getValue("OEBPS/nav.xhtml").data, Charsets.UTF_8)
        assertTrue(navText.contains("href=\"chapter_0001.xhtml\""))
        assertTrue(navText.contains("href=\"chapter_0002.xhtml\""))
        assertFalse(navText.contains("smil"))
    }

    @Test
    fun textChapterEscapesAndSanitizes() {
        val xhtml = builder.renderTextChapterXhtml(
            chapterNumber = 3,
            chapterTitle = "A & B <title>",
            blocks = listOf(
                TextBlock.Heading(2, "小見出し 1"), // タイトルと異なるので出力される
                TextBlock.Heading(9, "深すぎる見出し"), // level は 6 に丸める
                TextBlock.Paragraph("同じ文", "同じ文"),
                TextBlock.Paragraph("同じ文", "同じ文"), // 連続重複はスキップ
                TextBlock.Paragraph("制御\u0001文字", "制御\u0001文字"),
                TextBlock.Paragraph("", "   "), // 空はスキップ
            ),
        )
        val doc = parseXml(xhtml.toByteArray(Charsets.UTF_8))
        val body = doc.element("body")
        val children = (0 until body.childNodes.length)
            .map { body.childNodes.item(it) }
            .filterIsInstance<Element>()
        assertEquals(listOf("h2", "h2", "h6", "p", "p"), children.map { it.tagName })
        assertEquals("s003_0001", children[0].getAttribute("id"))
        assertEquals("A & B <title>", children[0].textContent)
        assertEquals("s003_0002", children[1].getAttribute("id"))
        assertEquals("s003_0004", children[3].getAttribute("id"))
        assertEquals("同じ文", children[3].textContent)
        assertEquals("s003_0005", children[4].getAttribute("id"))
        assertEquals("制御文字", children[4].textContent)
    }

    @Test
    fun textChapterFallsBackToEscapedTextWhenXhtmlIsEmpty() {
        val xhtml = builder.renderTextChapterXhtml(
            chapterNumber = 1,
            chapterTitle = "タイトル",
            blocks = listOf(TextBlock.Paragraph("", "本文 <1> & 2")),
        )
        assertTrue(xhtml.contains("<p id=\"s001_0002\">本文 &lt;1&gt; &amp; 2</p>"))
        val doc = parseXml(xhtml.toByteArray(Charsets.UTF_8))
        val p = doc.element("p")
        assertEquals("本文 <1> & 2", p.textContent)
    }

    @Test(expected = java.io.IOException::class)
    fun textOnlyEpubRejectsEmptyChapters() {
        builder.buildTextOnlyEpub(metadata(), emptyList(), File(tempFolder.root, "empty.epub"))
    }

    // ------------------------------------------------------------------
    // 時間表記
    // ------------------------------------------------------------------

    @Test
    fun durationAndClockFormatting() {
        assertEquals("0:00:00.000", WebEpubBuilder.formatDuration(0.0))
        assertEquals("1:02:05.500", WebEpubBuilder.formatDuration(3725.5))
        assertEquals("0:00:00.000", WebEpubBuilder.formatDuration(-3.0))
        assertEquals("0:00:00.000", WebEpubBuilder.formatDuration(Double.NaN))
        assertEquals("0:01:00.000", WebEpubBuilder.formatDuration(59.9996))
        assertEquals("12.346s", WebEpubBuilder.formatClock(12.3456))
        assertEquals("0.000s", WebEpubBuilder.formatClock(-1.0))
    }

    @Test
    fun xmlEscaperHandlesInvalidCharactersAndAttributes() {
        assertEquals("ab", XmlEscaper.sanitize("a\u0000b"))
        assertEquals("a\tb\nc", XmlEscaper.sanitize("a\tb\nc"))
        assertEquals("", XmlEscaper.sanitize(null))
        assertEquals("&lt;a&gt; &amp; b", XmlEscaper.escapeText("<a> & b"))
        assertEquals("&quot;a&quot; &#39;b&#39; &amp; &lt;c&gt;", XmlEscaper.escapeAttr("\"a\" 'b' & <c>"))
    }
}
