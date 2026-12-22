package com.github.naofum.daisydownloader.core.epub

import com.github.naofum.daisydownloader.core.XmlEscaper
import com.github.naofum.daisydownloader.core.crawl.TextBlock
import nl.siegmann.epublib.domain.Book
import nl.siegmann.epublib.domain.Date
import nl.siegmann.epublib.domain.Identifier
import nl.siegmann.epublib.domain.Resource
import nl.siegmann.epublib.domain.SpineReference
import nl.siegmann.epublib.domain.TOCReference
import nl.siegmann.epublib.epub.EpubWriter
import nl.siegmann.epublib.service.MediatypeService
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.Locale
import javax.xml.namespace.QName

/**
 * 取得済みの Web ページ・音声から EPUB3 を生成する。
 *
 * androiddaisyreader の VoiceEpubConverter / EpubAssembler と同じ構造:
 * - 音声つき: 1 音声 = 1 章。chapter_000N.xhtml + smil/chapter_000N.smil + audio/audio_000N.mp3。
 *   OPF に media-overlay と media:duration を出力する。
 * - テキストのみ: 音声・SMIL・media-overlay を含めない。1 ページ = 1 章。
 *   見出し・段落に id（s{章3桁}_{連番4桁}）を付与し、androiddaisyreader の TTS 読み上げに対応する。
 */
class WebEpubBuilder {

    fun buildMultimediaEpub(
        meta: EpubMetadata,
        chapters: List<MultimediaChapter>,
        outputFile: File,
    ): File {
        if (chapters.isEmpty()) throw IOException("音声チャプターがありません")
        val book = newBook(meta)
        var totalSeconds = 0.0
        val navEntries = ArrayList<Pair<String, String>>(chapters.size)

        chapters.forEachIndexed { index, chapter ->
            val number = index + 1
            val num = String.format(Locale.ROOT, "%04d", number)
            val chapterId = "chapter_$num"
            val xhtmlHref = "chapter_$num.xhtml"
            val smilId = "smil_$num"
            val smilHref = "smil/chapter_$num.smil"
            val audioId = "audio_$num"
            val audioHref = "audio/audio_$num.mp3"
            val spanId = String.format(Locale.ROOT, "s%03d_0001", number)
            val title = XmlEscaper.sanitize(chapter.title).trim().ifBlank { "音声$number" }

            if (!chapter.audioFile.isFile) {
                throw IOException("音声ファイルが見つかりません: ${chapter.audioFile}")
            }
            val audioBytes = chapter.audioFile.readBytes()
            book.resources.add(Resource(audioId, audioBytes, audioHref, MediatypeService.MP3, null))

            val xhtml = renderAudioChapterXhtml(title, spanId)
            val xhtmlResource = Resource(
                chapterId,
                xhtml.toByteArray(StandardCharsets.UTF_8),
                xhtmlHref,
                MediatypeService.XHTML,
                StandardCharsets.UTF_8.name(),
            )
            book.resources.add(xhtmlResource)

            val durationSeconds = Mp3Duration.readSeconds(chapter.audioFile)
            val smil = renderSmil(
                chapterHref = "../$xhtmlHref",
                spanId = spanId,
                audioHref = "../$audioHref",
                durationSeconds = durationSeconds,
            )
            val smilResource = Resource(
                smilId,
                smil.toByteArray(StandardCharsets.UTF_8),
                smilHref,
                MediatypeService.SMIL,
                StandardCharsets.UTF_8.name(),
            )
            book.resources.add(smilResource)

            val spineReference = SpineReference(xhtmlResource)
            spineReference.setMediaOverlay(smilId)
            book.spine.addSpineReference(spineReference)

            book.tableOfContents.addTOCReference(TOCReference(title, xhtmlResource))
            book.mediaOverlayDurations[chapterId] = formatDuration(durationSeconds)
            if (durationSeconds > 0) totalSeconds += durationSeconds
            navEntries += title to xhtmlHref
        }

        addNav(book, navEntries)
        book.mediaTotalDuration = formatDuration(totalSeconds)
        write(book, outputFile)
        return outputFile
    }

    fun buildTextOnlyEpub(
        meta: EpubMetadata,
        chapters: List<TextChapter>,
        outputFile: File,
    ): File {
        if (chapters.isEmpty()) throw IOException("テキストチャプターがありません")
        val book = newBook(meta)
        val navEntries = ArrayList<Pair<String, String>>(chapters.size)

        chapters.forEachIndexed { index, chapter ->
            val number = index + 1
            val num = String.format(Locale.ROOT, "%04d", number)
            val title = XmlEscaper.sanitize(chapter.title).trim().ifBlank { "ページ$number" }
            val xhtmlHref = "chapter_$num.xhtml"
            val xhtml = renderTextChapterXhtml(number, title, chapter.blocks)
            val resource = Resource(
                "chapter_$num",
                xhtml.toByteArray(StandardCharsets.UTF_8),
                xhtmlHref,
                MediatypeService.XHTML,
                StandardCharsets.UTF_8.name(),
            )
            book.resources.add(resource)
            book.spine.addSpineReference(SpineReference(resource))
            book.tableOfContents.addTOCReference(TOCReference(title, resource))
            navEntries += title to xhtmlHref
        }

        addNav(book, navEntries)
        write(book, outputFile)
        return outputFile
    }

    // ------------------------------------------------------------------
    // XHTML / SMIL / nav 生成
    // ------------------------------------------------------------------

    fun renderAudioChapterXhtml(title: String, spanId: String): String {
        val safeTitle = XmlEscaper.escapeText(title)
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<!DOCTYPE html>\n")
            append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"ja\" lang=\"ja\">\n")
            append("<head><meta charset=\"UTF-8\"/><title>").append(safeTitle).append("</title>")
            append("<link rel=\"stylesheet\" type=\"text/css\" href=\"css/style.css\"/></head>\n")
            append("<body>\n")
            append("<h2>").append(safeTitle).append("</h2>\n")
            append("<p><span id=\"").append(XmlEscaper.escapeAttr(spanId)).append("\">").append(safeTitle).append("</span></p>\n")
            append("</body>\n</html>\n")
        }
    }

    fun renderSmil(
        chapterHref: String,
        spanId: String,
        audioHref: String,
        durationSeconds: Double,
    ): String {
        val textSrc = XmlEscaper.escapeAttr("$chapterHref#$spanId")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<smil xmlns=\"http://www.w3.org/ns/SMIL\" version=\"3.0\" ")
            append("xmlns:epub=\"http://www.idpf.org/2007/ops\" ")
            append("epub:prefix=\"z3998: http://www.daisy.org/z3998/2012/vocab/structure/\">\n")
            append("<body>\n")
            append("<seq id=\"seq_1\" epub:textref=\"").append(XmlEscaper.escapeAttr(chapterHref)).append("\" ")
            append("epub:type=\"bodymatter chapter\">\n")
            append("<par id=\"par_1\">\n")
            append("<text src=\"").append(textSrc).append("\"/>\n")
            append("<audio src=\"").append(XmlEscaper.escapeAttr(audioHref)).append("\"")
            if (durationSeconds > 0) {
                append(" clipBegin=\"0.000s\" clipEnd=\"").append(formatClock(durationSeconds)).append("\"")
            }
            append("/>\n")
            append("</par>\n")
            append("</seq>\n")
            append("</body>\n</smil>\n")
        }
    }

    fun renderTextChapterXhtml(chapterNumber: Int, chapterTitle: String, blocks: List<TextBlock>): String {
        val title = XmlEscaper.sanitize(chapterTitle).trim().ifBlank { "ページ$chapterNumber" }
        val safeTitle = XmlEscaper.escapeText(title)
        val body = StringBuilder()
        var sequence = 1
        fun nextId(): String = String.format(Locale.ROOT, "s%03d_%04d", chapterNumber, sequence++)

        // 章の先頭には必ず id 付き見出しを置く（androiddaisyreader のセクション認識のため）
        body.append("<h2 id=\"").append(nextId()).append("\">").append(safeTitle).append("</h2>\n")

        var previousText: String? = title
        var leading = true
        for (block in blocks) {
            val text = XmlEscaper.sanitize(block.text).trim()
            if (text.isEmpty()) continue
            if (leading && block is TextBlock.Heading && text == title) {
                continue
            }
            leading = false
            if (text == previousText) continue
            previousText = text
            val id = nextId()
            when (block) {
                is TextBlock.Heading -> {
                    val level = block.level.coerceIn(1, 6)
                    val tag = "h$level"
                    body.append('<').append(tag).append(" id=\"").append(id).append("\">")
                        .append(XmlEscaper.escapeText(text))
                        .append("</").append(tag).append(">\n")
                }
                is TextBlock.Paragraph -> {
                    val inline = XmlEscaper.sanitize(block.xhtml).trim().ifEmpty { XmlEscaper.escapeText(text) }
                    body.append("<p id=\"").append(id).append("\">").append(inline).append("</p>\n")
                }
            }
        }

        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<!DOCTYPE html>\n")
            append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"ja\" lang=\"ja\">\n")
            append("<head><meta charset=\"UTF-8\"/><title>").append(safeTitle).append("</title>")
            append("<link rel=\"stylesheet\" type=\"text/css\" href=\"css/style.css\"/></head>\n")
            append("<body>\n")
            append(body)
            append("</body>\n</html>\n")
        }
    }

    private fun addNav(book: Book, entries: List<Pair<String, String>>) {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<!DOCTYPE html>\n")
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"ja\" lang=\"ja\">\n")
        sb.append("<head><meta charset=\"UTF-8\"/><title>目次</title></head>\n")
        sb.append("<body>\n")
        sb.append("<nav epub:type=\"toc\" id=\"toc\">\n")
        sb.append("<h1>目次</h1>\n")
        sb.append("<ol>\n")
        for ((title, href) in entries) {
            sb.append("<li><a href=\"").append(XmlEscaper.escapeAttr(href)).append("\">")
                .append(XmlEscaper.escapeText(title)).append("</a></li>\n")
        }
        sb.append("</ol>\n</nav>\n</body>\n</html>\n")

        val navResource = Resource(
            "nav",
            sb.toString().toByteArray(StandardCharsets.UTF_8),
            "nav.xhtml",
            MediatypeService.XHTML,
            StandardCharsets.UTF_8.name(),
        )
        navResource.properties = "nav"
        book.resources.add(navResource)
    }

    private fun newBook(meta: EpubMetadata): Book {
        val book = Book()
        val md = book.metadata
        val title = XmlEscaper.sanitize(meta.title).trim().ifBlank { "無題" }
        md.addTitle(title)
        md.language = meta.language.ifBlank { "ja" }
        val uuid = meta.identifier.trim()
        val urnUuid = if (uuid.startsWith("urn:", ignoreCase = true)) uuid else "urn:uuid:$uuid"
        md.addIdentifier(Identifier(Identifier.Scheme.UUID, urnUuid))
        md.addDate(Date(meta.date ?: LocalDate.now().toString()))
        if (!meta.sourceUrl.isNullOrBlank()) {
            md.otherProperties[QName(DC_NAMESPACE, "source")] = meta.sourceUrl.trim()
        }
        book.resources.add(
            Resource(
                "style",
                CSS.toByteArray(StandardCharsets.UTF_8),
                "css/style.css",
                MediatypeService.CSS,
                StandardCharsets.UTF_8.name(),
            ),
        )
        return book
    }

    private fun write(book: Book, outputFile: File) {
        val parent = outputFile.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("出力ディレクトリを作成できません: $parent")
        }
        FileOutputStream(outputFile).use { fos ->
            EpubWriter().write(book, fos)
        }
    }

    companion object {
        private const val DC_NAMESPACE = "http://purl.org/dc/elements/1.1/"

        private const val CSS =
            "body { line-height: 1.8; margin: 1em; }\n" +
                "h1, h2, h3, h4, h5, h6 { line-height: 1.5; }\n" +
                "p { margin: 0.8em 0; }\n" +
                "ruby rt { font-size: 0.6em; }\n"

        /** 秒数を SMIL の clock-value 形式（例: 12.345s）に変換する。 */
        @JvmStatic
        fun formatClock(seconds: Double): String {
            val safe = if (seconds.isNaN() || seconds < 0) 0.0 else seconds
            return String.format(Locale.ROOT, "%.3fs", safe)
        }

        /** 秒数を media:duration 形式（H:MM:SS.mmm）に変換する。 */
        @JvmStatic
        fun formatDuration(totalSeconds: Double): String {
            var value = if (totalSeconds.isNaN() || totalSeconds < 0) 0.0 else totalSeconds
            var whole = value.toLong()
            var hours = (whole / 3600).toInt()
            var minutes = ((whole % 3600) / 60).toInt()
            var seconds = (whole % 60).toInt()
            var millis = Math.round((value - whole) * 1000).toInt()
            if (millis == 1000) {
                millis = 0
                seconds++
                if (seconds == 60) {
                    seconds = 0
                    minutes++
                    if (minutes == 60) {
                        minutes = 0
                        hours++
                    }
                }
            }
            return String.format(Locale.ROOT, "%d:%02d:%02d.%03d", hours, minutes, seconds, millis)
        }
    }
}
