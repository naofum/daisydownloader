package com.github.naofum.daisydownloader.core.crawl

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

/**
 * 共有 URL を起点に、同一サイト内を深さ指定で幅優先探索（BFS）する。
 *
 * - 深さ 0 = 共有されたページのみ
 * - 深さ 1 = 共有ページからリンクされたページまで
 * - ページ内の出現順・発見順を保つ
 */
class PageCrawler(
    private val fetcher: PageFetcher,
    private val scanner: HtmlScanner = HtmlScanner(),
    private val maxPages: Int = DEFAULT_MAX_PAGES,
) {

    /**
     * @param startUrl 共有された URL
     * @param depth 0..3（範囲外は丸める）
     * @param onPageScanned ページを 1 件走査するごとに呼ばれる（走査済みページ数, 発見済み音声数, 未処理のページ数）
     */
    suspend fun crawl(
        startUrl: String,
        depth: Int,
        onPageScanned: (pagesScanned: Int, audioFound: Int, pagesPending: Int) -> Unit = { _, _, _ -> },
    ): CrawlResult {
        val rawStart = startUrl.trim()
        // 共有 URL 自体が音声ファイルの場合
        if (UrlUtils.isAudioUrl(rawStart) && UrlUtils.isHttpUrl(rawStart)) {
            val audioUrl = rawStart
            val title = UrlUtils.baseNameOf(audioUrl).ifBlank { "音声" }
            val link = AudioLink(title = title, url = audioUrl, pageUrl = audioUrl)
            return CrawlResult(
                startUrl = audioUrl,
                bookTitle = title,
                pages = emptyList(),
                audioLinks = listOf(link),
                warnings = emptyList(),
            )
        }

        val normalizedStart = UrlUtils.normalizePageUrl(rawStart)
            ?: throw IOException("URL が不正です: $startUrl")
        val startHost = UrlUtils.hostOf(normalizedStart)
            ?: throw IOException("URL が不正です: $startUrl")
        val maxDepth = depth.coerceIn(0, MAX_DEPTH)

        data class QueueItem(val url: String, val depth: Int)

        val warnings = ArrayList<String>()
        val queue = ArrayDeque<QueueItem>()
        queue.add(QueueItem(normalizedStart, 0))
        val visited = HashSet<String>()
        visited.add(normalizedStart)

        val pages = ArrayList<CrawledPage>()
        val allAudio = LinkedHashMap<String, AudioLink>()
        var limitReached = false

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            if (pages.size >= maxPages) {
                limitReached = true
                break
            }
            val item = queue.removeFirst()
            val fetched: FetchedPage = try {
                fetcher.fetch(item.url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (item.depth == 0) {
                    throw IOException("ページを取得できませんでした: ${e.message ?: e.javaClass.simpleName}", e)
                }
                warnings += "ページを取得できませんでした（スキップ）: ${item.url}"
                onPageScanned(pages.size, allAudio.size, queue.size)
                continue
            }
            currentCoroutineContext().ensureActive()

            val finalUrl = UrlUtils.normalizePageUrl(fetched.finalUrl) ?: item.url
            if (finalUrl != item.url && !visited.add(finalUrl)) {
                onPageScanned(pages.size, allAudio.size, queue.size)
                continue
            }

            val document = try {
                scanner.parseDocument(fetched.bytes, fetched.charsetName, finalUrl)
            } catch (e: Exception) {
                if (item.depth == 0) {
                    throw IOException("ページを解析できませんでした: ${e.message ?: e.javaClass.simpleName}", e)
                }
                warnings += "ページを解析できませんでした（スキップ）: $item.url"
                onPageScanned(pages.size, allAudio.size, queue.size)
                continue
            }

            val fallbackTitle = UrlUtils.hostOf(finalUrl) ?: finalUrl
            val scan = scanner.scan(document, finalUrl, fallbackTitle)
            val title = scan.title.ifBlank { fallbackTitle }

            for (audio in scan.audioLinks) {
                if (!allAudio.containsKey(audio.url)) {
                    allAudio[audio.url] = audio
                }
            }
            pages += CrawledPage(
                url = finalUrl,
                title = title,
                depth = item.depth,
                audioLinks = scan.audioLinks,
                blocks = scan.blocks,
            )
            if (item.depth < maxDepth) {
                for (link in scan.pageLinks) {
                    currentCoroutineContext().ensureActive()
                    val host = UrlUtils.hostOf(link) ?: continue
                    if (!UrlUtils.sameSite(startHost, host)) continue
                    if (visited.contains(link)) continue
                    if (pages.size + queue.size >= maxPages) {
                        limitReached = true
                        break
                    }
                    visited.add(link)
                    queue.add(QueueItem(link, item.depth + 1))
                }
            }
            onPageScanned(pages.size, allAudio.size, queue.size)
        }

        if (limitReached) {
            warnings += "ページ数の上限（${maxPages}件）に達したため、一部のページを探索しませんでした"
        }

        val bookTitle = pages.firstOrNull()?.title?.ifBlank { null }
            ?: UrlUtils.hostOf(normalizedStart)
            ?: "無題"

        return CrawlResult(
            startUrl = normalizedStart,
            bookTitle = bookTitle,
            pages = pages,
            audioLinks = allAudio.values.toList(),
            warnings = warnings,
            limitReached = limitReached,
        )
    }

    companion object {
        const val DEFAULT_MAX_PAGES = 300
        const val MAX_DEPTH = 3
    }
}
