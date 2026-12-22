package com.github.naofum.daisydownloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.github.naofum.daisydownloader.core.crawl.AudioDownloader
import com.github.naofum.daisydownloader.core.crawl.CrawlResult
import com.github.naofum.daisydownloader.core.crawl.OkHttpPageFetcher
import com.github.naofum.daisydownloader.core.crawl.PageCrawler
import com.github.naofum.daisydownloader.core.epub.EpubMetadata
import com.github.naofum.daisydownloader.core.epub.MultimediaChapter
import com.github.naofum.daisydownloader.core.epub.TextChapter
import com.github.naofum.daisydownloader.core.epub.WebEpubBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * 探索・音声ダウンロード・EPUB 作成・保存を実行するフォアグラウンドサービス。
 * アプリを離れたり画面を消しても処理を継続する。
 */
class ConversionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobLock = Any()
    private var job: Job? = null

    private val coordinator: ConversionCoordinator
        get() = (application as DaisyDownloaderApp).coordinator

    @Volatile
    private var lastNotifyAt = 0L

    @Volatile
    private var lastNotifyKey = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL)?.trim()
                if (url.isNullOrEmpty()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                val format = if (intent.getStringExtra(EXTRA_FORMAT) == FORMAT_TEXT) {
                    EpubFormat.TEXT_ONLY
                } else {
                    EpubFormat.MULTIMEDIA
                }
                val depth = intent.getIntExtra(EXTRA_DEPTH, 0).coerceIn(0, PageCrawler.MAX_DEPTH)
                val request = ConversionRequest(url, format, depth)
                enterForeground(ConversionState.Scanning())
                startJob { workDir -> runStart(request, workDir) }
            }

            ACTION_CONTINUE_TEXT -> {
                enterForeground(ConversionState.Building(EpubFormat.TEXT_ONLY))
                startJob { workDir -> runContinueText(workDir) }
            }

            ACTION_CANCEL -> {
                val current = synchronized(jobLock) { job }
                if (current != null && current.isActive) {
                    current.cancel()
                } else {
                    coordinator.updateState(ConversionState.Idle)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
            }

            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // ジョブ管理
    // ------------------------------------------------------------------

    private fun startJob(block: suspend (File) -> Unit) {
        val previous = synchronized(jobLock) { job }
        previous?.cancel()
        val workDir = File(cacheDir, "conversion-" + UUID.randomUUID())
        val newJob = serviceScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                workDir.mkdirs()
                block(workDir)
            } catch (e: CancellationException) {
                coordinator.updateState(ConversionState.Idle)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "conversion failed", e)
                coordinator.updateState(ConversionState.Failed(friendlyMessage(e)))
            } finally {
                workDir.deleteRecursively()
                synchronized(jobLock) {
                    if (job === self) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
        synchronized(jobLock) { job = newJob }
        newJob.start()
    }

    // ------------------------------------------------------------------
    // パイプライン
    // ------------------------------------------------------------------

    private suspend fun runStart(request: ConversionRequest, workDir: File) {
        coordinator.beginRequest(request)
        publish(ConversionState.Scanning(), forceNotify = true)

        val crawler = PageCrawler(OkHttpPageFetcher())
        var scanFraction = 0f
        val crawl = crawler.crawl(request.url, request.depth) { pages, audio, pending ->
            val knownPages = pages + pending
            val raw = if (knownPages <= 0) 1f else pages.toFloat() / knownPages
            // 探索中に新しいリンクが見つかると分母が増えるため、進捗が後戻りしないように最大値を保つ
            scanFraction = maxOf(scanFraction, raw).coerceIn(0f, 1f)
            publish(ConversionState.Scanning(pages, audio, scanFraction), forceNotify = false)
        }
        coordinator.rememberScan(request, crawl)

        if (request.format == EpubFormat.MULTIMEDIA) {
            if (crawl.audioLinks.isEmpty()) {
                coordinator.updateState(ConversionState.AwaitingAudioDecision(request))
                return
            }
            val initial = ConversionState.Downloading(0, crawl.audioLinks.size, 0f)
            publish(initial, forceNotify = true)
            var downloadFraction = 0f
            val downloadResult = AudioDownloader().downloadAll(
                links = crawl.audioLinks,
                audioDir = File(workDir, "audio"),
            ) { completed, total, fraction ->
                downloadFraction = maxOf(downloadFraction, fraction).coerceIn(0f, 1f)
                publish(ConversionState.Downloading(completed, total, downloadFraction), forceNotify = false)
            }
            if (downloadResult.downloaded.isEmpty()) {
                coordinator.updateState(ConversionState.Failed(getString(R.string.error_all_audio_failed)))
                return
            }
            buildMultimedia(crawl, downloadResult, workDir)
        } else {
            buildText(crawl, workDir)
        }
    }

    private suspend fun runContinueText(workDir: File) {
        val crawl = coordinator.cachedCrawl
        val request = coordinator.activeRequest
        if (crawl == null || request == null) {
            coordinator.updateState(ConversionState.Failed(getString(R.string.error_no_cached_scan)))
            return
        }
        buildText(crawl, workDir)
    }

    private suspend fun buildMultimedia(
        crawl: CrawlResult,
        downloadResult: AudioDownloader.Result,
        workDir: File,
    ) {
        publish(ConversionState.Building(EpubFormat.MULTIMEDIA), forceNotify = true)
        val chapters = downloadResult.downloaded.mapIndexed { index, audio ->
            MultimediaChapter(
                title = audio.link.title.ifBlank { getString(R.string.audio_title_fallback, index + 1) },
                audioFile = audio.file,
            )
        }
        val outFile = File(workDir, "output.epub")
        withContext(Dispatchers.IO) {
            WebEpubBuilder().buildMultimediaEpub(metadataFor(crawl), chapters, outFile)
        }
        saveEpub(
            crawl = crawl,
            outFile = outFile,
            format = EpubFormat.MULTIMEDIA,
            chapterCount = chapters.size,
            failedAudioCount = downloadResult.failed.size,
        )
    }

    private suspend fun buildText(crawl: CrawlResult, workDir: File) {
        val chapters = crawl.pages.mapNotNull { page ->
            if (page.blocks.isEmpty()) null else TextChapter(page.title, page.blocks)
        }
        if (chapters.isEmpty()) {
            coordinator.updateState(ConversionState.Failed(getString(R.string.error_no_text)))
            return
        }
        publish(ConversionState.Building(EpubFormat.TEXT_ONLY), forceNotify = true)
        val outFile = File(workDir, "output.epub")
        withContext(Dispatchers.IO) {
            WebEpubBuilder().buildTextOnlyEpub(metadataFor(crawl), chapters, outFile)
        }
        saveEpub(
            crawl = crawl,
            outFile = outFile,
            format = EpubFormat.TEXT_ONLY,
            chapterCount = chapters.size,
            failedAudioCount = 0,
        )
    }

    private suspend fun saveEpub(
        crawl: CrawlResult,
        outFile: File,
        format: EpubFormat,
        chapterCount: Int,
        failedAudioCount: Int,
    ) {
        publish(ConversionState.Saving(format), forceNotify = true)
        val title = crawl.bookTitle.ifBlank { getString(R.string.default_book_title) }
        val saved = withContext(Dispatchers.IO) {
            EpubStore.save(this@ConversionService, outFile, title)
        }
        val skippedPages = crawl.warnings.count { it.contains("（スキップ）") }
        val result = ConversionResult(
            uri = saved.uri.toString(),
            displayName = saved.displayName,
            location = saved.location,
            bookTitle = title,
            format = format,
            chapterCount = chapterCount,
            failedAudioCount = failedAudioCount,
            skippedPageCount = skippedPages,
            warnings = crawl.warnings,
        )
        coordinator.updateState(ConversionState.Completed(result))
    }

    private fun metadataFor(crawl: CrawlResult): EpubMetadata = EpubMetadata(
        title = crawl.bookTitle.ifBlank { getString(R.string.default_book_title) },
        sourceUrl = crawl.startUrl,
        date = LocalDate.now().toString(),
    )

    private fun friendlyMessage(e: Exception): String {
        val message = e.message?.trim()
        return if (!message.isNullOrEmpty()) message else e.javaClass.simpleName
    }

    // ------------------------------------------------------------------
    // 通知
    // ------------------------------------------------------------------

    private fun publish(state: ConversionState, forceNotify: Boolean) {
        coordinator.updateState(state)
        updateNotification(state, forceNotify)
    }

    private fun enterForeground(initial: ConversionState) {
        val notification = buildNotification(initial)
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        lastNotifyKey = notificationKey(initial)
        lastNotifyAt = SystemClock.elapsedRealtime()
    }

    private fun updateNotification(state: ConversionState, force: Boolean) {
        val key = notificationKey(state)
        val now = SystemClock.elapsedRealtime()
        if (!force) {
            if (key == lastNotifyKey) return
            if (now - lastNotifyAt < 500L) return
        }
        lastNotifyKey = key
        lastNotifyAt = now
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(state))
        } catch (e: SecurityException) {
            // 通知権限が無い場合は通知のみ抑制（処理は継続）
        }
    }

    private fun notificationKey(state: ConversionState): String = when (state) {
        is ConversionState.Scanning -> "scan:${state.pagesScanned}:${state.audioFound}:${state.overallPercent()}"
        is ConversionState.Downloading -> "dl:${state.completed}:${state.total}:${state.overallPercent()}"
        is ConversionState.Building -> "build:${state.format}"
        is ConversionState.Saving -> "save:${state.format}"
        else -> state.javaClass.simpleName
    }

    private fun buildNotification(state: ConversionState): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        val baseText = when (state) {
            is ConversionState.Scanning ->
                getString(R.string.phase_scanning_detail, state.pagesScanned, state.audioFound)
            is ConversionState.Downloading ->
                getString(R.string.phase_downloading_detail, state.completed, state.total)
            is ConversionState.Building -> getString(R.string.phase_building)
            is ConversionState.Saving -> getString(R.string.phase_saving)
            else -> getString(R.string.notification_preparing)
        }
        val percent = state.overallPercent()
        builder.setContentText(getString(R.string.notification_progress_text, baseText, percent))
        builder.setProgress(100, percent, false)
        builder.addAction(0, getString(R.string.notification_cancel), cancelPendingIntent())
        return builder.build()
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelPendingIntent(): PendingIntent {
        val intent = Intent(this, ConversionService::class.java).setAction(ACTION_CANCEL)
        return PendingIntent.getService(
            this,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "ConversionService"
        private const val CHANNEL_ID = "epub_conversion"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.github.naofum.daisydownloader.action.START"
        const val ACTION_CONTINUE_TEXT = "com.github.naofum.daisydownloader.action.CONTINUE_TEXT"
        const val ACTION_CANCEL = "com.github.naofum.daisydownloader.action.CANCEL"

        const val EXTRA_URL = "url"
        const val EXTRA_FORMAT = "format"
        const val EXTRA_DEPTH = "depth"

        const val FORMAT_MULTIMEDIA = "multimedia"
        const val FORMAT_TEXT = "text"

        fun start(context: Context, request: ConversionRequest) {
            val intent = Intent(context, ConversionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, request.url)
                putExtra(
                    EXTRA_FORMAT,
                    if (request.format == EpubFormat.TEXT_ONLY) FORMAT_TEXT else FORMAT_MULTIMEDIA,
                )
                putExtra(EXTRA_DEPTH, request.depth)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun continueTextOnly(context: Context) {
            val intent = Intent(context, ConversionService::class.java).setAction(ACTION_CONTINUE_TEXT)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, ConversionService::class.java).setAction(ACTION_CANCEL)
            try {
                context.startService(intent)
            } catch (e: IllegalStateException) {
                // バックグラウンド起動制限に引っかかった場合は無視（通常はアプリが前面にいる）
            }
        }
    }
}
