package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.crawl.HtmlScanner
import com.github.naofum.daisydownloader.core.crawl.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class HtmlScannerTest {

    private val scanner = HtmlScanner()
    private val baseUrl = "https://example.com/voice/index.html"

    // ------------------------------------------------------------------
    // 音声リンク
    // ------------------------------------------------------------------

    @Test
    fun extractsAudioLinksWithTitleResolution() {
        val html = """
            <html><head><title>音声版</title></head><body>
            <h2>今月の特集</h2>
            <table>
              <tr><td>市報こだいら 4月号</td><td><a href="/voice/april.mp3">MP3（2.3MB）</a></td></tr>
            </table>
            <p><a href="may.mp3">音声版 5月号 [MP3 3.2MB]</a></p>
            <p><a href="june.mp3" aria-label="6月号">再生</a></p>
            <p><a href="july.mp3"></a></p>
            <p><a href="/other/page.html">ページ</a> <a href="next.m4a">m4a</a></p>
            </body></html>
        """.trimIndent()
        val doc = scanner.parseDocument(html, baseUrl)
        val links = scanner.extractAudioLinks(doc, baseUrl)

        assertEquals(4, links.size)
        assertEquals("市報こだいら 4月号", links[0].title)
        assertEquals("https://example.com/voice/april.mp3", links[0].url)
        assertEquals("音声版 5月号", links[1].title)
        assertEquals("https://example.com/voice/may.mp3", links[1].url)
        assertEquals("6月号", links[2].title)
        assertEquals("https://example.com/voice/june.mp3", links[2].url)
        // テキストも aria-label も無いので直前の見出しにフォールバック
        assertEquals("今月の特集", links[3].title)
        assertEquals("https://example.com/voice/july.mp3", links[3].url)
        assertEquals(baseUrl, links[0].pageUrl)
    }

    @Test
    fun fallsBackToFileNameWhenNoContext() {
        val html = """
            <html><body>
            <p><a href="voice_2026.mp3"></a></p>
            <p><a href="audio.mp3">audio</a></p>
            <p><a href="%E9%9F%B3%E5%A3%B0.mp3">音声</a></p>
            </body></html>
        """.trimIndent()
        val links = scanner.extractAudioLinks(scanner.parseDocument(html, baseUrl), baseUrl)
        assertEquals(listOf("voice_2026", "audio", "音声"), links.map { it.title })
    }

    @Test
    fun deduplicatesAudioUrls() {
        val html = """
            <html><body>
            <a href="/a.mp3">1面</a>
            <a href="/a.mp3#second">1面（再）</a>
            <a href="/b.mp3">2面</a>
            </body></html>
        """.trimIndent()
        val links = scanner.extractAudioLinks(scanner.parseDocument(html, baseUrl), baseUrl)
        assertEquals(listOf("1面", "2面"), links.map { it.title })
        assertEquals(listOf("https://example.com/a.mp3", "https://example.com/b.mp3"), links.map { it.url })
    }

    @Test
    fun cleanAudioTitleRemovesSizeAndTimeNotation() {
        assertEquals("音声版 4月号", scanner.cleanAudioTitle("音声版 4月号 [MP3 2.3MB]"))
        assertEquals("音声版 4月号", scanner.cleanAudioTitle("音声版 4月号（3分20秒）"))
        assertEquals("音声版 4月号（第2回）", scanner.cleanAudioTitle("音声版 4月号（第2回）(1.5MB)"))
        // サイズ表記だけを除くと「MP3」が残るが、汎用文言のためタイトルとしては採用されない
        assertEquals("MP3", scanner.cleanAudioTitle("MP3（2.3MB）"))
    }

    @Test
    fun pageWithOnlyGenericLinksProducesNoAudio() {
        val html = """<html><body><a href="x.mp3">MP3</a><a href="y.mp3">ダウンロード</a></body></html>"""
        val links = scanner.extractAudioLinks(scanner.parseDocument(html, baseUrl), baseUrl)
        assertEquals(2, links.size)
        assertEquals(listOf("x", "y"), links.map { it.title })
    }

    // ------------------------------------------------------------------
    // ページリンク
    // ------------------------------------------------------------------

    @Test
    fun extractsCandidatePageLinksOnly() {
        val html = """
            <html><body>
            <a href="page1.html">1</a>
            <a href="/voice/page1.html#top">重複</a>
            <a href="dir/">ディレクトリ</a>
            <a href="mailto:test@example.com">メール</a>
            <a href="javascript:void(0)">JS</a>
            <a href="#local">同一ページ</a>
            <a href="doc.pdf">PDF</a>
            <a href="a.mp3">音声</a>
            <a href="https://other.example/x.html">外部</a>
            </body></html>
        """.trimIndent()
        val links = scanner.extractPageLinks(scanner.parseDocument(html, baseUrl))
        assertEquals(
            listOf(
                "https://example.com/voice/page1.html",
                "https://example.com/voice/dir/",
                "https://other.example/x.html",
            ),
            links,
        )
    }

    @Test
    fun pageLinksExcludeSiteChrome() {
        val html = """
            <html><body>
            <header><a href="/top.html">トップ</a></header>
            <nav><a href="/menu.html">メニュー</a></nav>
            <main><a href="/voice/page1.html">1</a></main>
            <footer><a href="/policy.html">ポリシー</a></footer>
            </body></html>
        """.trimIndent()
        val links = scanner.extractPageLinks(scanner.parseDocument(html, baseUrl))
        assertEquals(listOf("https://example.com/voice/page1.html"), links)
    }

    // ------------------------------------------------------------------
    // タイトル・文字コード
    // ------------------------------------------------------------------

    @Test
    fun titlePrecedence() {
        val og = scanner.parseDocument(
            """<html><head><title>HTMLタイトル</title><meta property="og:title" content="OGタイトル"></head><body></body></html>""",
            baseUrl,
        )
        assertEquals("OGタイトル", scanner.extractTitle(og))

        val title = scanner.parseDocument("""<html><head><title> HTMLタイトル </title></head><body><h1>見出し</h1></body></html>""", baseUrl)
        assertEquals("HTMLタイトル", scanner.extractTitle(title))

        val h1 = scanner.parseDocument("""<html><head></head><body><h1>見出し</h1></body></html>""", baseUrl)
        assertEquals("見出し", scanner.extractTitle(h1))

        val none = scanner.parseDocument("""<html><body></body></html>""", baseUrl)
        assertEquals("example.com", scanner.extractTitle(none, "example.com"))
    }

    @Test
    fun parsesShiftJisByMetaCharset() {
        val html = """
            <html><head>
            <meta http-equiv="Content-Type" content="text/html; charset=Shift_JIS">
            <title>小平市報 音声版</title></head>
            <body><h2>今月の声のたより</h2>
            <a href="voice01.mp3">4月20日号</a></body></html>
        """.trimIndent()
        val bytes = html.toByteArray(Charset.forName("Shift_JIS"))
        val doc = scanner.parseDocument(bytes, null, baseUrl)
        val result = scanner.scan(doc, baseUrl)
        assertEquals("小平市報 音声版", result.title)
        assertEquals(1, result.audioLinks.size)
        assertEquals("4月20日号", result.audioLinks[0].title)
    }

    @Test
    fun scanCombinesEverything() {
        val html = """
            <html><head><title>音声ページ</title></head><body>
            <main><h1>音声ページ</h1><p>本文です。</p><a href="a.mp3">1面</a><a href="next.html">次へ</a></main>
            </body></html>
        """.trimIndent()
        val result = scanner.scan(scanner.parseDocument(html, baseUrl), baseUrl)
        assertEquals("音声ページ", result.title)
        assertEquals(1, result.audioLinks.size)
        assertEquals(listOf("https://example.com/voice/next.html"), result.pageLinks)
        assertTrue(result.blocks.any { it.text == "本文です。" })
    }

    // ------------------------------------------------------------------
    // 本文ブロック抽出
    // ------------------------------------------------------------------

    @Test
    fun extractBlocksRemovesNoiseAndKeepsStructure() {
        val html = """
            <html><body>
            <header><a href="/">サイト名</a></header>
            <nav><ul><li>グローバルナビ</li></ul></nav>
            <div id="content">
              <h2>特集</h2>
              <p>これは<strong>重要な</strong>本文です。<ruby>漢字<rp>(</rp><rt>かんじ</rt><rp>)</rp></ruby>も読めます。
                 <a href="x.html">リンク文字</a><script>var noise = 1;</script></p>
              <ul><li>項目1</li><li>項目2</li></ul>
              <table><tr><th>見出し</th><th>値</th></tr><tr><td>1面</td><td>2.3MB</td></tr></table>
              <blockquote>引用文</blockquote>
              <div class="breadcrumb">ホーム &gt; 音声</div>
              <footer>フッター</footer>
              <img src="a.jpg" alt="画像">
            </div>
            </body></html>
        """.trimIndent()
        val blocks = scanner.extractBlocks(scanner.parseDocument(html, baseUrl))
        val texts = blocks.map { it.text }

        assertEquals(
            listOf(
                "特集",
                "これは重要な本文です。漢字も読めます。 リンク文字",
                "・項目1",
                "・項目2",
                "見出し 値",
                "1面 2.3MB",
                "引用文",
            ),
            texts,
        )
        assertTrue(blocks[0] is TextBlock.Heading && (blocks[0] as TextBlock.Heading).level == 2)
        val paragraph = blocks[1] as TextBlock.Paragraph
        assertTrue(paragraph.xhtml.contains("<strong>重要な</strong>"))
        assertTrue(paragraph.xhtml.contains("<ruby>漢字<rt>かんじ</rt></ruby>"))
        assertFalse(paragraph.xhtml.contains("<a"))
        assertFalse(paragraph.xhtml.contains("script"))
        assertTrue(texts.none { it.contains("グローバルナビ") || it.contains("サイト名") || it.contains("フッター") || it.contains("ホーム") })
    }

    @Test
    fun nestedListKeepsParentAndChildText() {
        val html = """
            <html><body><main>
            <h2>目次</h2>
            <ul>
              <li>親項目<ul><li>子項目A</li><li>子項目B</li></ul></li>
              <li>次の項目</li>
            </ul>
            </main></body></html>
        """.trimIndent()
        val texts = scanner.extractBlocks(scanner.parseDocument(html, baseUrl)).map { it.text }
        assertEquals(listOf("目次", "・親項目", "・子項目A", "・子項目B", "・次の項目"), texts)
    }

    @Test
    fun definitionListCombinesDtAndDd() {
        val html = """
            <html><body><main>
            <h2>用語</h2>
            <dl><dt>音声版</dt><dd>音声で聞く広報紙です。</dd><dt>点字版</dt><dd>点字で読む広報紙です。</dd></dl>
            </main></body></html>
        """.trimIndent()
        val texts = scanner.extractBlocks(scanner.parseDocument(html, baseUrl)).map { it.text }
        assertEquals(listOf("用語", "音声版：音声で聞く広報紙です。", "点字版：点字で読む広報紙です。"), texts)
    }

    @Test
    fun deduplicatesConsecutiveSameTextAndDropsEmpty() {
        val html = """
            <html><body><main>
            <h2>見出し</h2>
            <p>同じ文</p><p>同じ文</p><p>   </p><p>次の文</p>
            </main></body></html>
        """.trimIndent()
        val texts = scanner.extractBlocks(scanner.parseDocument(html, baseUrl)).map { it.text }
        assertEquals(listOf("見出し", "同じ文", "次の文"), texts)
    }

    @Test
    fun fallsBackToBodyWhenNoMainContainer() {
        val html = """
            <html><body>
            <h1>タイトル</h1>
            <p>本文1</p>
            <p>本文2</p>
            </body></html>
        """.trimIndent()
        val texts = scanner.extractBlocks(scanner.parseDocument(html, baseUrl)).map { it.text }
        assertEquals(listOf("タイトル", "本文1", "本文2"), texts)
    }

    @Test
    fun choosesLargestContentRoot() {
        val longText = "あ".repeat(250)
        val html = """
            <html><body>
            <div class="content"><p>短い</p></div>
            <div class="main"><h2>見出し</h2><p>$longText</p></div>
            </body></html>
        """.trimIndent()
        val texts = scanner.extractBlocks(scanner.parseDocument(html, baseUrl)).map { it.text }
        assertEquals(listOf("見出し", longText), texts)
    }

    @Test
    fun escapesXmlSpecialCharacters() {
        val html = """<html><body><main><p>1 &lt; 2 &amp; "引用"</p></main></body></html>"""
        val blocks = scanner.extractBlocks(scanner.parseDocument(html, baseUrl))
        val p = blocks.single() as TextBlock.Paragraph
        assertEquals("1 < 2 & \"引用\"", p.text)
        assertEquals("1 &lt; 2 &amp; \"引用\"", p.xhtml)
    }
}
