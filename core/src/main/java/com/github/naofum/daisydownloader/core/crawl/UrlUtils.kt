package com.github.naofum.daisydownloader.core.crawl

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** URL の判定・正規化ユーティリティ。 */
object UrlUtils {

    /** 音声ファイルとして扱う拡張子（小文字、ドットなし）。 */
    val AUDIO_EXTENSIONS = setOf("mp3")

    /** ページとして辿らない拡張子（小文字、ドットなし）。 */
    val NON_PAGE_EXTENSIONS = setOf(
        "mp3", "m4a", "wav", "ogg", "oga", "aac", "flac", "opus",
        "mp4", "m4v", "mov", "avi", "wmv", "webm", "mkv", "mpg", "mpeg",
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "ico", "tif", "tiff",
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "rtf", "odt", "ods", "odp",
        "zip", "gz", "tgz", "bz2", "xz", "7z", "rar", "tar", "lzh",
        "css", "js", "mjs", "json", "xml", "rss", "atom", "txt", "csv", "tsv",
        "woff", "woff2", "ttf", "otf", "eot", "exe", "apk", "dmg", "iso",
    )

    fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    fun stripFragment(url: String): String {
        val i = url.indexOf('#')
        return if (i >= 0) url.substring(0, i) else url
    }

    /** URL のパス末尾の拡張子（小文字、ドットなし）。無ければ null。 */
    fun pathExtension(url: String): String? {
        val withoutFragment = stripFragment(url)
        val withoutQuery = withoutFragment.substringBefore('?')
        val afterScheme = withoutQuery.substringAfter("://", withoutQuery)
        val path = afterScheme.substringAfter('/', "")
        if (path.isEmpty()) return null
        val last = path.substringAfterLast('/')
        val dot = last.lastIndexOf('.')
        if (dot < 0 || dot == last.length - 1) return null
        val ext = last.substring(dot + 1).lowercase()
        if (ext.any { !it.isLetterOrDigit() }) return null
        return ext
    }

    fun isAudioUrl(url: String): Boolean = pathExtension(url) in AUDIO_EXTENSIONS

    /** クロール対象のページ URL か（http/https で、音声・画像・文書等の拡張子でない）。 */
    fun isCandidatePageUrl(url: String): Boolean {
        if (!isHttpUrl(url)) return false
        val ext = pathExtension(url) ?: return true
        return ext !in NON_PAGE_EXTENSIONS
    }

    fun hostOf(url: String): String? {
        val httpUrl = url.toHttpUrlOrNull() ?: return null
        return httpUrl.host.lowercase()
    }

    /**
     * 同一サイト判定。同じホスト、またはどちらかがもう一方のサブドメインなら true。
     * 例: www.city.ota.tokyo.jp と city.ota.tokyo.jp は同一サイト。
     */
    fun sameSite(hostA: String, hostB: String): Boolean {
        val a = hostA.lowercase().trimEnd('.')
        val b = hostB.lowercase().trimEnd('.')
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || a.endsWith(".$b") || b.endsWith(".$a")
    }

    /** フラグメントを除去し、OkHttp の正規化を適用した URL。不正なら null。 */
    fun normalizePageUrl(url: String): String? {
        if (!isHttpUrl(url)) return null
        val httpUrl = url.toHttpUrlOrNull() ?: return null
        return httpUrl.newBuilder().fragment(null).build().toString()
    }

    /** 音声 URL の同一性判定キー（フラグメント除去のみ。クエリはファイル識別に含める）。 */
    fun audioKey(url: String): String = stripFragment(url)

    /** URL のファイル名部分（URL デコード済み、クエリ・フラグメント除去）。 */
    fun fileNameOf(url: String): String {
        val withoutFragment = stripFragment(url).substringBefore('?')
        val path = withoutFragment.substringAfter("://", withoutFragment).substringAfter('/', "")
        val raw = path.substringAfterLast('/')
        return decode(raw)
    }

    /** 拡張子を除いたファイル名。空なら "audio"。 */
    fun baseNameOf(url: String): String {
        val name = fileNameOf(url)
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        return base.ifBlank { "audio" }
    }

    private fun decode(value: String): String {
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        } catch (e: Exception) {
            value
        }
    }
}
