package com.github.naofum.daisydownloader.core.share

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

/**
 * 共有 Intent の EXTRA_TEXT / EXTRA_SUBJECT から変換対象の URL を抽出する。
 *
 * Chrome の「ページを共有」は EXTRA_SUBJECT にページタイトル、EXTRA_TEXT に URL を入れて送る。
 * アプリによっては「タイトル + 改行 + URL」や HTML を送るため、最初の http(s) URL を拾う。
 */
object SharedTextParser {

    private val URL_REGEX = Regex("""https?://[^\s<>"'　]+""", RegexOption.IGNORE_CASE)
    private const val TRAILING_SIMPLE = ".,;:!?、。，．；：！？\"'「」『』【】〈〉《》"

    /**
     * @param text EXTRA_TEXT（プレーンテキスト、または HTML の文字列）
     * @param html EXTRA_TEXT が text/html の場合の HTML（null 可）
     * @param subject EXTRA_SUBJECT（タイトル。単体では URL 抽出に使わない）
     */
    fun extractUrl(text: String?, html: String? = null, subject: String? = null): String? {
        if (!html.isNullOrBlank()) {
            val fromHtml = extractFromHtml(html)
            if (fromHtml != null) return fromHtml
        }
        if (!text.isNullOrBlank()) {
            // HTML が text 側に入っているケースにも対応
            if (text.contains("<a", ignoreCase = true) && text.contains("href", ignoreCase = true)) {
                val fromHtml = extractFromHtml(text)
                if (fromHtml != null) return fromHtml
            }
            val fromText = extractFromText(text)
            if (fromText != null) return fromText
        }
        if (!subject.isNullOrBlank()) {
            return extractFromText(subject)
        }
        return null
    }

    fun extractFromHtml(html: String): String? {
        val doc = Jsoup.parse(html)
        for (a in doc.select("a[href]")) {
            val href = a.attr("href").trim()
            val trimmed = trimUrl(href)
            if (isValidHttpUrl(trimmed)) return trimmed
        }
        return null
    }

    fun extractFromText(text: String): String? {
        for (match in URL_REGEX.findAll(text)) {
            val candidate = trimUrl(match.value)
            if (isValidHttpUrl(candidate)) return candidate
        }
        return null
    }

    private fun isValidHttpUrl(url: String): Boolean {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return false
        }
        return url.toHttpUrlOrNull() != null
    }

    private fun trimUrl(raw: String): String {
        var s = raw.trim()
        while (s.isNotEmpty()) {
            val c = s.last()
            if (c in TRAILING_SIMPLE) {
                s = s.dropLast(1)
                continue
            }
            if ((c == ')' && s.count { it == '(' } < s.count { it == ')' }) ||
                (c == ']' && s.count { it == '[' } < s.count { it == ']' }) ||
                (c == '}' && s.count { it == '{' } < s.count { it == '}' }) ||
                (c == '）' && s.count { it == '（' } < s.count { it == '）' })
            ) {
                s = s.dropLast(1)
                continue
            }
            // 末尾のファイル名に付いた句読点（例: "voice.mp3。"）は上で処理済み
            if (c == '>' || c == '<') {
                s = s.dropLast(1)
                continue
            }
            break
        }
        return s
    }
}
