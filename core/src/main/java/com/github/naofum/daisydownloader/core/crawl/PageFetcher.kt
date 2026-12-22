package com.github.naofum.daisydownloader.core.crawl

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 取得したページの生データ。文字コード判定は HtmlScanner（jsoup）に委ねる。 */
class FetchedPage(
    val requestedUrl: String,
    val finalUrl: String,
    val bytes: ByteArray,
    val charsetName: String?,
)

interface PageFetcher {
    @Throws(IOException::class)
    suspend fun fetch(url: String): FetchedPage
}

/** OkHttp によるページ取得。リダイレクト追従・タイムアウト・キャンセル対応。 */
class OkHttpPageFetcher(
    private val client: OkHttpClient = defaultClient(),
) : PageFetcher {

    override suspend fun fetch(url: String): FetchedPage = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ja,en;q=0.8")
            .build()
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    try {
                        if (!resp.isSuccessful) {
                            throw IOException("HTTP ${resp.code}")
                        }
                        val body = resp.body ?: throw IOException("応答が空です")
                        val contentType = body.contentType()
                        if (contentType != null) {
                            val type = contentType.type.lowercase()
                            val subtype = contentType.subtype.lowercase()
                            val isTextLike = type == "text" || subtype.contains("html") || subtype.contains("xml")
                            if (!isTextLike) {
                                throw IOException("ページではない応答です (${contentType})")
                            }
                        }
                        val bytes = body.bytes()
                        if (bytes.isEmpty()) throw IOException("応答が空です")
                        val charsetName = contentType?.charset(null)?.name()
                        val result = FetchedPage(
                            requestedUrl = url,
                            finalUrl = resp.request.url.toString(),
                            bytes = bytes,
                            charsetName = charsetName,
                        )
                        if (cont.isActive) cont.resume(result)
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            }
        })
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Mobile Safari/537.36 DaisyDownloader/1.0"

        const val ACCEPT_LANGUAGE = "ja,en;q=0.8"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}
