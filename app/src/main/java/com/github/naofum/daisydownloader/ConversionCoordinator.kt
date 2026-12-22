package com.github.naofum.daisydownloader

import com.github.naofum.daisydownloader.core.crawl.CrawlResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 変換ジョブの状態と探索結果キャッシュを保持する。
 * フォアグラウンドサービス（ConversionService）と UI（MainViewModel）が同一プロセス内で共有する。
 */
class ConversionCoordinator {

    private val _state = MutableStateFlow<ConversionState>(ConversionState.Idle)
    val state: StateFlow<ConversionState> = _state.asStateFlow()

    @Volatile
    var cachedCrawl: CrawlResult? = null
        private set

    @Volatile
    var activeRequest: ConversionRequest? = null
        private set

    fun updateState(state: ConversionState) {
        _state.value = state
    }

    fun beginRequest(request: ConversionRequest) {
        activeRequest = request
        cachedCrawl = null
    }

    fun rememberScan(request: ConversionRequest, crawl: CrawlResult) {
        activeRequest = request
        cachedCrawl = crawl
    }

    /** 実行中（完了・失敗・判断待ちを除く）か。 */
    fun isJobActive(): Boolean = when (_state.value) {
        is ConversionState.Scanning,
        is ConversionState.Downloading,
        is ConversionState.Building,
        is ConversionState.Saving,
        -> true
        else -> false
    }

    /** ジョブ・キャッシュを破棄して Idle に戻す。 */
    fun reset() {
        activeRequest = null
        cachedCrawl = null
        _state.value = ConversionState.Idle
    }
}
