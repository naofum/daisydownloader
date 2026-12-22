package com.github.naofum.daisydownloader.core.crawl

/** ページ内で見つけた音声ファイルへのリンク。 */
data class AudioLink(
    val title: String,
    val url: String,
    val pageUrl: String,
)

/** 本文のブロック要素。テキストのみ EPUB の章本文に使う。 */
sealed interface TextBlock {
    val text: String

    /** 見出し（level は 1..6）。text はプレーンテキスト。 */
    data class Heading(val level: Int, override val text: String) : TextBlock

    /**
     * 段落。xhtml はエスケープ済みのインライン XHTML（ruby / strong / em / br を含み得る）。
     * text はプレーンテキスト。
     */
    data class Paragraph(val xhtml: String, override val text: String) : TextBlock
}

/** 走査した 1 ページ分の結果。 */
data class CrawledPage(
    val url: String,
    val title: String,
    val depth: Int,
    val audioLinks: List<AudioLink>,
    val blocks: List<TextBlock>,
)

/** クロール全体の結果。 */
data class CrawlResult(
    val startUrl: String,
    val bookTitle: String,
    val pages: List<CrawledPage>,
    val audioLinks: List<AudioLink>,
    val warnings: List<String>,
    val limitReached: Boolean = false,
)
