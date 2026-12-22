package com.github.naofum.daisydownloader

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import com.github.naofum.daisydownloader.core.crawl.UrlUtils
import com.github.naofum.daisydownloader.core.share.SharedTextParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val coordinator: ConversionCoordinator =
        (application as DaisyDownloaderApp).coordinator

    /** サービスが更新するジョブ状態。 */
    val jobState: StateFlow<ConversionState> = coordinator.state

    /** URL 入力 〜 変換設定画面のローカル状態。 */
    data class SetupState(
        val url: String = "",
        val urlError: Boolean = false,
        val format: EpubFormat = EpubFormat.MULTIMEDIA,
        val depth: Int = 0,
        val showOptions: Boolean = false,
        val shareRequestId: Int = 0,
    )

    private val _setup = MutableStateFlow(SetupState())
    val setup: StateFlow<SetupState> = _setup.asStateFlow()

    /**
     * 共有 Intent（ACTION_SEND / ACTION_VIEW）を受け取り、URL が取れれば変換設定画面へ進む。
     * 通常起動（ACTION_MAIN）や URL が取れない共有では URL 入力画面を表示する。
     */
    fun onShareIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_VIEW) return
        if (coordinator.isJobActive()) return
        val url = extractSharedUrl(intent)
        val shareRequestId = _setup.value.shareRequestId + 1
        coordinator.reset()
        _setup.value = if (url != null) {
            SetupState(url = url, showOptions = true, shareRequestId = shareRequestId)
        } else {
            SetupState(shareRequestId = shareRequestId)
        }
    }

    private fun extractSharedUrl(intent: Intent): String? {
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                if (intent.type == "text/html") {
                    SharedTextParser.extractUrl(text = null, html = text, subject = subject)
                } else {
                    SharedTextParser.extractUrl(text = text, subject = subject)
                }
            }
            Intent.ACTION_VIEW -> intent.dataString?.trim()?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }
            else -> null
        }
    }

    fun onUrlChanged(value: String) {
        // 改行が混入すると URL として無効になるため取り除く
        val cleaned = value.replace("\r", "").replace("\n", "")
        _setup.value = _setup.value.copy(url = cleaned, urlError = false)
    }

    /** URL 入力画面の「次へ」。URL が不正なら false。 */
    fun onNextFromUrl(): Boolean {
        val url = _setup.value.url.trim()
        val valid = UrlUtils.isHttpUrl(url) && UrlUtils.normalizePageUrl(url) != null
        if (!valid) {
            _setup.value = _setup.value.copy(urlError = true)
            return false
        }
        _setup.value = _setup.value.copy(url = url, urlError = false, showOptions = true)
        return true
    }

    fun onFormatSelected(format: EpubFormat) {
        _setup.value = _setup.value.copy(format = format)
    }

    fun onDepthSelected(depth: Int) {
        _setup.value = _setup.value.copy(depth = depth.coerceIn(0, 3))
    }

    fun onStartConversion() {
        if (coordinator.isJobActive()) return
        val s = _setup.value
        val request = ConversionRequest(url = s.url.trim(), format = s.format, depth = s.depth)
        coordinator.reset()
        ConversionService.start(getApplication(), request)
    }

    /** 音声 0 件の警告から「テキストのみで作成」を選択。取得済みの探索結果を再利用する。 */
    fun onCreateTextOnly() {
        if (coordinator.cachedCrawl == null) {
            coordinator.updateState(ConversionState.Failed(getApplication<Application>().getString(R.string.error_no_cached_scan)))
            return
        }
        coordinator.updateState(ConversionState.Building(EpubFormat.TEXT_ONLY))
        ConversionService.continueTextOnly(getApplication())
    }

    fun onCancelConfirmed() {
        ConversionService.cancel(getApplication())
    }

    /** 警告・エラー表示から設定画面へ戻る。 */
    fun onBackToOptions() {
        if (coordinator.isJobActive()) return
        coordinator.reset()
        _setup.value = _setup.value.copy(showOptions = true)
    }

    /** 変換設定画面から URL 入力画面へ戻る。 */
    fun onBackToUrl() {
        if (coordinator.isJobActive()) return
        coordinator.reset()
        _setup.value = _setup.value.copy(showOptions = false, urlError = false)
    }

    /** 結果画面から「続けて変換」。 */
    fun onConvertAnother() {
        coordinator.reset()
        _setup.value = SetupState()
    }
}
