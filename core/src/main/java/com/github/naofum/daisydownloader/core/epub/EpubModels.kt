package com.github.naofum.daisydownloader.core.epub

import com.github.naofum.daisydownloader.core.crawl.TextBlock
import java.io.File

/** EPUB の書誌情報。 */
data class EpubMetadata(
    val title: String,
    val language: String = "ja",
    val sourceUrl: String? = null,
    val identifier: String = java.util.UUID.randomUUID().toString(),
    val date: String? = null,
)

/** 音声つきマルチメディア EPUB の 1 章（1 音声 = 1 章）。 */
data class MultimediaChapter(
    val title: String,
    val audioFile: File,
)

/** テキストのみ EPUB の 1 章（1 ページ = 1 章）。 */
data class TextChapter(
    val title: String,
    val blocks: List<TextBlock>,
)
