package com.github.naofum.daisydownloader.core.crawl

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 音声ファイルを並列（既定 3 件）でダウンロードする。
 * 個々の失敗はリトライし、それでも失敗したものは FailedAudio として返す（スキップして続行）。
 */
class AudioDownloader(
    private val client: OkHttpClient = OkHttpPageFetcher.defaultClient(),
    private val maxConcurrency: Int = 3,
    private val maxRetries: Int = 2,
    private val retryDelayMillis: Long = 400L,
) {

    data class DownloadedAudio(val link: AudioLink, val file: File, val bytes: Long)

    data class FailedAudio(val link: AudioLink, val reason: String)

    data class Result(val downloaded: List<DownloadedAudio>, val failed: List<FailedAudio>)

    /**
     * @param audioDir 保存先ディレクトリ（既存ファイルは削除してから使う）
     * @param onProgress (完了ファイル数, 全件数, 0..1 の進捗)
     */
    suspend fun downloadAll(
        links: List<AudioLink>,
        audioDir: File,
        onProgress: (completed: Int, total: Int, fraction: Float) -> Unit = { _, _, _ -> },
    ): Result = coroutineScope {
        if (!audioDir.exists() && !audioDir.mkdirs()) {
            throw IOException("作業ディレクトリを作成できません: $audioDir")
        }
        audioDir.listFiles()?.forEach { if (it.isFile) it.delete() }
        val total = links.size
        if (total == 0) return@coroutineScope Result(emptyList(), emptyList())

        val completed = AtomicInteger(0)
        val inFlight = ConcurrentHashMap<Int, Float>()
        val progressLock = Any()
        var lastEmit = 0L

        fun computeFraction(): Float {
            var sum = completed.get().toFloat()
            for (v in inFlight.values) sum += v.coerceIn(0f, 0.99f)
            return (sum / total).coerceIn(0f, 1f)
        }

        fun emitProgress(force: Boolean) {
            synchronized(progressLock) {
                val now = System.currentTimeMillis()
                if (!force && now - lastEmit < 120L) return
                lastEmit = now
                onProgress(completed.get(), total, computeFraction())
            }
        }

        val semaphore = Semaphore(maxConcurrency)
        val results = links.mapIndexed { index, link ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val dest = File(audioDir, String.format(Locale.ROOT, "source_%04d.mp3", index + 1))
                    var lastError: Exception? = null
                    for (attempt in 0..maxRetries) {
                        ensureActive()
                        try {
                            val bytes = downloadOnce(link.url, dest, index, inFlight) { fraction ->
                                inFlight[index] = fraction
                                emitProgress(false)
                            }
                            inFlight.remove(index)
                            completed.incrementAndGet()
                            emitProgress(true)
                            return@withPermit DownloadedAudio(link, dest, bytes)
                        } catch (e: CancellationException) {
                            inFlight.remove(index)
                            dest.delete()
                            File(dest.path + ".part").delete()
                            throw e
                        } catch (e: Exception) {
                            inFlight.remove(index)
                            lastError = e
                            if (attempt < maxRetries) {
                                delay(retryDelayMillis * (attempt + 1))
                            }
                        }
                    }
                    File(dest.path + ".part").delete()
                    inFlight.remove(index)
                    completed.incrementAndGet()
                    emitProgress(true)
                    FailedAudio(
                        link,
                        lastError?.message ?: lastError?.javaClass?.simpleName ?: "ダウンロードに失敗しました",
                    )
                }
            }
        }.awaitAll()

        val downloaded = results.filterIsInstance<DownloadedAudio>()
        val failed = results.filterIsInstance<FailedAudio>()
        emitProgress(true)
        Result(downloaded, failed)
    }

    private suspend fun downloadOnce(
        url: String,
        dest: File,
        index: Int,
        inFlight: ConcurrentHashMap<Int, Float>,
        onFraction: (Float) -> Unit,
    ): Long = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpPageFetcher.USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", OkHttpPageFetcher.ACCEPT_LANGUAGE)
            .build()
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val part = File(dest.path + ".part")
                try {
                    response.use { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                        val body = resp.body ?: throw IOException("応答が空です")
                        val contentType = body.contentType()
                        if (contentType != null && contentType.type.equals("text", ignoreCase = true)) {
                            throw IOException("音声ファイルではない応答です (${contentType})")
                        }
                        val length = body.contentLength()
                        var total = 0L
                        FileOutputStream(part).use { out ->
                            body.byteStream().use { input ->
                                val buffer = ByteArray(16 * 1024)
                                while (true) {
                                    if (!cont.isActive) throw IOException("キャンセルされました")
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    out.write(buffer, 0, read)
                                    total += read
                                    if (length > 0) {
                                        onFraction((total.toFloat() / length).coerceAtMost(0.99f))
                                    }
                                }
                            }
                        }
                        if (total <= 0L) throw IOException("空のファイルです")
                        if (dest.exists()) dest.delete()
                        if (!part.renameTo(dest)) {
                            part.copyTo(dest, overwrite = true)
                            part.delete()
                        }
                        if (cont.isActive) cont.resume(total)
                    }
                } catch (e: Exception) {
                    part.delete()
                    if (cont.isActive) {
                        cont.resumeWithException(if (e is IOException) e else IOException(e.message, e))
                    }
                }
            }
        })
    }
}
