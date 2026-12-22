package com.github.naofum.daisydownloader.core.crawl

import com.github.naofum.daisydownloader.core.XmlEscaper
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.ByteArrayInputStream

/**
 * HTML ページからタイトル・音声リンク・ページリンク・本文ブロックを抽出する。
 * ページ取得（通信）は行わない。
 */
class HtmlScanner {

    data class ScanResult(
        val title: String,
        val audioLinks: List<AudioLink>,
        val pageLinks: List<String>,
        val blocks: List<TextBlock>,
    )

    /** バイト列から Document を作る。charsetName が null なら HTML の meta charset 等から jsoup が判定する。 */
    fun parseDocument(bytes: ByteArray, charsetName: String?, baseUrl: String): Document {
        return Jsoup.parse(ByteArrayInputStream(bytes), charsetName, baseUrl)
    }

    fun parseDocument(html: String, baseUrl: String): Document {
        return Jsoup.parse(html, baseUrl)
    }

    fun scan(document: Document, pageUrl: String, fallbackTitle: String? = null): ScanResult {
        val title = extractTitle(document, fallbackTitle)
        val audioLinks = extractAudioLinks(document, pageUrl)
        val pageLinks = extractPageLinks(document)
        val blocks = extractBlocks(document)
        return ScanResult(title, audioLinks, pageLinks, blocks)
    }

    // ------------------------------------------------------------------
    // タイトル
    // ------------------------------------------------------------------

    fun extractTitle(doc: Document, fallbackTitle: String? = null): String {
        val og = cleanTitle(doc.selectFirst("meta[property=og:title]")?.attr("content"))
        if (og.isNotEmpty()) return og
        val title = cleanTitle(doc.title())
        if (title.isNotEmpty()) return title
        val h1 = cleanTitle(doc.selectFirst("h1")?.text())
        if (h1.isNotEmpty()) return h1
        return cleanTitle(fallbackTitle).ifEmpty { "無題" }
    }

    // ------------------------------------------------------------------
    // 音声リンク
    // ------------------------------------------------------------------

    fun extractAudioLinks(doc: Document, pageUrl: String): List<AudioLink> {
        val result = LinkedHashMap<String, AudioLink>()
        var lastHeading: String? = null
        for (el in doc.getAllElements()) {
            when (el.normalName()) {
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    val heading = cleanTitle(el.text())
                    if (heading.isNotEmpty()) lastHeading = heading
                }
                "a" -> {
                    val rawHref = el.absUrl("href").ifEmpty { el.attr("href") }
                    if (!UrlUtils.isHttpUrl(rawHref) || !UrlUtils.isAudioUrl(rawHref)) continue
                    val url = UrlUtils.stripFragment(rawHref.trim())
                    if (result.containsKey(url)) continue
                    val title = resolveAudioTitle(el, url, lastHeading)
                    result[url] = AudioLink(title = title, url = url, pageUrl = pageUrl)
                }
            }
        }
        return result.values.toList()
    }

    private fun resolveAudioTitle(anchor: Element, url: String, lastHeading: String?): String {
        val linkText = cleanTitle(anchor.text())
        val ariaLabel = cleanTitle(anchor.attr("aria-label"))
        val titleAttr = cleanTitle(anchor.attr("title"))
        val rowContext = extractRowContext(anchor)
        val candidates = listOfNotNull(linkText, ariaLabel, titleAttr, rowContext, lastHeading)
        for (candidate in candidates) {
            if (isMeaningfulAudioTitle(candidate, url)) {
                return cleanAudioTitle(candidate)
            }
        }
        val base = cleanTitle(UrlUtils.baseNameOf(url))
        return base.ifEmpty { "音声" }
    }

    /** 同じ tr 内の、このリンクを含まないセルのテキスト（無ければ strong / b）。 */
    private fun extractRowContext(anchor: Element): String? {
        val row = anchor.closest("tr") ?: return null
        val cells = row.select("th, td")
        for (cell in cells) {
            if (cell.select("a").any { it === anchor }) continue
            val text = cleanTitle(cell.text())
            if (text.isNotEmpty() && !isSizeOnly(text)) return text
        }
        val strong = row.select("strong, b").firstOrNull { s -> s.select("a").none { it === anchor } }
        val strongText = cleanTitle(strong?.text())
        return strongText.takeIf { it.isNotEmpty() }
    }

    private fun isMeaningfulAudioTitle(text: String, url: String): Boolean {
        val t = cleanTitle(text)
        if (t.isEmpty()) return false
        val lower = t.lowercase()
        if (lower in GENERIC_AUDIO_TITLES) return false
        if (lower == UrlUtils.fileNameOf(url).lowercase()) return false
        if (lower == UrlUtils.baseNameOf(url).lowercase()) return false
        if (UrlUtils.isHttpUrl(t)) return false
        val cleaned = cleanAudioTitle(t)
        if (cleaned.isEmpty()) return false
        // 「MP3（2.3MB）」のようにサイズ表記を除くと汎用文言だけが残るものはタイトルにしない
        if (cleaned.lowercase() in GENERIC_AUDIO_TITLES) return false
        return true
    }

    /** 音声リンクのタイトルからサイズ・時間表記を取り除く。 */
    fun cleanAudioTitle(raw: String): String {
        val removed = BRACKET_GROUP.replace(raw) { m ->
            if (isSizeOnly(m.groupValues[1])) "" else m.value
        }
        return cleanTitle(removed).trim(' ', '-', '‐', '−', '–', '—', '|', '/', '・', ':', '：', ',', '、')
    }

    private fun isSizeOnly(inner: String): Boolean {
        val t = inner.trim()
        if (t.isEmpty()) return false
        if (SIZE_PATTERN.containsMatchIn(t)) return true
        if (TIME_PATTERN.containsMatchIn(t)) return true
        val lower = t.lowercase()
        if (lower in GENERIC_AUDIO_TITLES) return true
        if (lower.startsWith("mp3 ") || lower.startsWith("mp3　")) return true
        return false
    }

    // ------------------------------------------------------------------
    // ページリンク
    // ------------------------------------------------------------------

    fun extractPageLinks(doc: Document): List<String> {
        // ヘッダ・ナビ・フッタ等のサイト共通部分のリンクは辿らない
        val cleaned = doc.clone()
        cleaned.select(NOISE_SELECTOR).remove()
        val seen = LinkedHashSet<String>()
        val current = UrlUtils.normalizePageUrl(doc.location())
        for (a in cleaned.select("a[href]")) {
            val abs = a.absUrl("href").trim()
            if (abs.isEmpty()) continue
            val normalized = UrlUtils.normalizePageUrl(abs) ?: continue
            if (!UrlUtils.isCandidatePageUrl(normalized)) continue
            // フラグメントのみのリンク等、現在のページ自身へのリンクは除く
            if (normalized == current) continue
            seen.add(normalized)
        }
        return seen.toList()
    }

    // ------------------------------------------------------------------
    // 本文ブロック抽出
    // ------------------------------------------------------------------

    fun extractBlocks(document: Document): List<TextBlock> {
        val doc = document.clone()
        doc.select(NOISE_SELECTOR).remove()
        doc.select(NOISE_CLASS_OR_ID_SELECTOR).remove()
        val root = chooseContentRoot(doc)
        val blocks = ArrayList<TextBlock>()
        collectBlocks(root, blocks)
        if (blocks.isEmpty()) fallbackBlocks(root, blocks)
        return dedupeConsecutive(blocks)
    }

    private fun chooseContentRoot(doc: Document): Element {
        var best: Element? = null
        var bestLength = 0
        for (selector in CONTENT_ROOT_SELECTORS) {
            for (candidate in doc.select(selector)) {
                val length = candidate.text().trim().length
                if (length >= 200) return candidate
                if (length > bestLength) {
                    best = candidate
                    bestLength = length
                }
            }
        }
        return best ?: doc.body() ?: doc
    }

    private fun collectBlocks(root: Element, blocks: MutableList<TextBlock>) {
        var pendingDt: String? = null
        fun flushDt() {
            val dt = pendingDt
            if (dt != null) {
                blocks += TextBlock.Paragraph(XmlEscaper.escapeText(dt), dt)
            }
            pendingDt = null
        }

        for (el in root.select(BLOCK_SELECTOR)) {
            when (el.normalName()) {
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    flushDt()
                    val text = plainTextOf(el)
                    if (text.isNotEmpty()) {
                        blocks += TextBlock.Heading(el.normalName().substring(1).toInt(), text)
                    }
                }
                "p" -> {
                    flushDt()
                    addParagraphFromElement(el, blocks)
                }
                "li" -> {
                    flushDt()
                    val hasNestedBlock = el.children().any {
                        it.normalName() in NESTED_BLOCK_TAGS && it.text().isNotBlank()
                    }
                    if (hasNestedBlock) {
                        val own = ownTextExcludingBlocks(el)
                        if (own.isNotEmpty()) {
                            blocks += TextBlock.Paragraph(XmlEscaper.escapeText("・$own"), "・$own")
                        }
                    } else {
                        val text = plainTextOf(el)
                        if (text.isNotEmpty()) {
                            blocks += TextBlock.Paragraph(XmlEscaper.escapeText("・$text"), "・$text")
                        }
                    }
                }
                "tr" -> {
                    flushDt()
                    val cells = el.children().filter { it.normalName() == "td" || it.normalName() == "th" }
                    val parts = cells.map { plainTextOf(it) }.filter { it.isNotEmpty() }
                    if (parts.isNotEmpty()) {
                        val text = parts.joinToString(" ")
                        blocks += TextBlock.Paragraph(XmlEscaper.escapeText(text), text)
                    }
                }
                "dt" -> {
                    flushDt()
                    pendingDt = plainTextOf(el).takeIf { it.isNotEmpty() }
                }
                "dd" -> {
                    val dd = plainTextOf(el)
                    val dt = pendingDt
                    pendingDt = null
                    if (dd.isNotEmpty()) {
                        val text = if (dt != null) "$dt：$dd" else dd
                        blocks += TextBlock.Paragraph(XmlEscaper.escapeText(text), text)
                    }
                }
                "pre", "blockquote" -> {
                    // 子にブロック要素があれば、子側の走査で処理される（jsoup の selectFirst は自分自身も含むため除外）
                    val nested = el.selectFirst("p, li, h1, h2, h3, h4, h5, h6, tr, blockquote, pre, table")
                    if (nested != null && nested !== el) continue
                    flushDt()
                    val lines = el.wholeText().split('\n').map { cleanTitle(it) }.filter { it.isNotEmpty() }
                    for (line in lines) {
                        blocks += TextBlock.Paragraph(XmlEscaper.escapeText(line), line)
                    }
                }
            }
        }
        flushDt()
    }

    private fun addParagraphFromElement(el: Element, blocks: MutableList<TextBlock>) {
        val text = plainTextOf(el)
        if (text.isEmpty()) return
        val sb = StringBuilder()
        appendInline(el, sb)
        val xhtml = sb.toString().trim()
        blocks += TextBlock.Paragraph(xhtml.ifEmpty { XmlEscaper.escapeText(text) }, text)
    }

    /** ルビの読み仮名（rt / rp）を除いたプレーンテキスト。 */
    private fun plainTextOf(el: Element): String {
        val clone = el.clone()
        clone.select("rt, rp").remove()
        clone.select("rb").unwrap()
        return cleanTitle(clone.text())
    }

    private fun ownTextExcludingBlocks(el: Element): String {
        val clone = el.clone()
        clone.select(NESTED_BLOCK_TAGS.joinToString(",")).remove()
        return cleanTitle(clone.text())
    }

    private fun appendInline(node: Node, sb: StringBuilder) {
        for (child in node.childNodes()) {
            when (child) {
                is TextNode -> sb.append(XmlEscaper.escapeText(child.text()))
                is Element -> when (child.normalName()) {
                    "br" -> sb.append("<br/>")
                    "ruby" -> appendRuby(child, sb)
                    "script", "style", "img", "picture", "video", "audio", "iframe", "svg", "noscript", "button", "select", "input", "textarea" -> {
                        // 出力しない
                    }
                    "strong", "b" -> {
                        sb.append("<strong>")
                        appendInline(child, sb)
                        sb.append("</strong>")
                    }
                    "em", "i" -> {
                        sb.append("<em>")
                        appendInline(child, sb)
                        sb.append("</em>")
                    }
                    "a" -> appendInline(child, sb) // リンクはテキストのみ
                    else -> appendInline(child, sb)
                }
            }
        }
    }

    private fun appendRuby(ruby: Element, sb: StringBuilder) {
        val inner = StringBuilder()
        var hasRt = false
        for (child in ruby.childNodes()) {
            when (child) {
                is TextNode -> inner.append(XmlEscaper.escapeText(child.text()))
                is Element -> when (child.normalName()) {
                    "rb" -> {
                        inner.append("<rb>")
                        appendInline(child, inner)
                        inner.append("</rb>")
                    }
                    "rt" -> {
                        hasRt = true
                        inner.append("<rt>")
                        appendInline(child, inner)
                        inner.append("</rt>")
                    }
                    "rp" -> {
                        // ルビ補助文字は出力しない
                    }
                    else -> appendInline(child, inner)
                }
            }
        }
        val innerText = inner.toString()
        if (hasRt && innerText.isNotBlank()) {
            sb.append("<ruby>").append(innerText).append("</ruby>")
        } else {
            // rt が無ければ中身だけを出力
            sb.append(innerText)
        }
    }

    private fun fallbackBlocks(root: Element, blocks: MutableList<TextBlock>) {
        val lines = root.wholeText().split('\n').map { cleanTitle(it) }.filter { it.isNotEmpty() }
        for (line in lines) {
            blocks += TextBlock.Paragraph(XmlEscaper.escapeText(line), line)
        }
    }

    private fun dedupeConsecutive(blocks: List<TextBlock>): List<TextBlock> {
        val result = ArrayList<TextBlock>(blocks.size)
        var previousText: String? = null
        for (block in blocks) {
            val text = cleanTitle(block.text)
            if (text.isEmpty()) continue
            if (text == previousText) continue
            previousText = text
            when (block) {
                is TextBlock.Heading -> result += TextBlock.Heading(block.level, text)
                is TextBlock.Paragraph -> result += TextBlock.Paragraph(block.xhtml.trim(), text)
            }
        }
        return result
    }

    private fun cleanTitle(raw: String?): String {
        if (raw == null) return ""
        return raw.replace(WHITESPACE_REGEX, " ").trim()
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("[\\s\\u3000\\u00A0]+")
        private val BRACKET_GROUP = Regex("[\\[\\(（【]([^\\[\\]\\(\\)（）【】]*)[\\]\\)）】]")
        private val SIZE_PATTERN = Regex("(?i)\\d+(\\.\\d+)?\\s*(mb|kb|gb|バイト|kbps|bps)")
        private val TIME_PATTERN = Regex("\\d+\\s*分|\\d+\\s*秒|\\d+:\\d+")

        private val GENERIC_AUDIO_TITLES = setOf(
            "mp3", "音声", "音声ファイル", "音声版", "音声データ", "ダウンロード", "再生", "こちら", "ここ",
            "here", "download", "play", "listen", "audio", "聞く", "聴く", "音声を聞く", "音声を聴く",
            "音声ダウンロード", "mp3ダウンロード", "mp3ファイル", "wav", "windows media audio",
            "window media audio", "click here", "more", "詳細", "開く",
        )

        private const val BLOCK_SELECTOR = "h1,h2,h3,h4,h5,h6,p,li,tr,dt,dd,pre,blockquote"
        private val NESTED_BLOCK_TAGS = setOf(
            "ul", "ol", "p", "table", "div", "blockquote", "pre", "dl", "section", "article",
        )

        private val CONTENT_ROOT_SELECTORS = listOf(
            "main", "[role=main]", "article", "#content", "#main", "#contents",
            ".content", ".main", ".entry-content",
        )

        private const val NOISE_SELECTOR =
            "script, style, noscript, iframe, svg, canvas, form, button, select, input, textarea, template, " +
                "nav, header, footer, aside, [role=navigation], [role=banner], [role=contentinfo], [role=search], [aria-hidden=true]"

        private const val NOISE_CLASS_OR_ID_SELECTOR =
            "div[class~=\"(?i).*(breadcrumb|pankuzu|sidebar|advert|adsbygoogle|sns-share|share-button).*\"], " +
                "div[id~=\"(?i).*(breadcrumb|pankuzu|sidebar|advert|adsbygoogle|sns-share|share-button).*\"], " +
                "ul[class~=\"(?i).*(breadcrumb|pankuzu|sidebar|sns-share).*\"], " +
                "aside[class~=\"(?i).*(sidebar|advert|sns-share).*\"], " +
                "section[class~=\"(?i).*(sidebar|advert|sns-share).*\"]"
    }
}
