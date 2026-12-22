package com.github.naofum.daisydownloader.core

/**
 * XML 1.0 で不正な制御文字を除去し、テキスト・属性値をエスケープするユーティリティ。
 */
object XmlEscaper {

    fun sanitize(value: String?): String {
        if (value == null) return ""
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == 0x9 || cp == 0xA || cp == 0xD ||
                (cp >= 0x20 && cp <= 0xD7FF) ||
                (cp >= 0xE000 && cp <= 0xFFFD) ||
                (cp >= 0x10000 && cp <= 0x10FFFF)
            ) {
                sb.appendCodePoint(cp)
            }
        }
        return sb.toString()
    }

    fun escapeText(value: String?): String {
        return sanitize(value)
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    fun escapeAttr(value: String?): String {
        return escapeText(value)
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }
}
