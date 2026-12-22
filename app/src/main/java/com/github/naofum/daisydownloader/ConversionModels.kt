package com.github.naofum.daisydownloader

import kotlin.math.roundToInt

/** 作成する EPUB の形式。 */
enum class EpubFormat {
    /** 音声つきマルチメディア EPUB（メディアオーバーレイ）。 */
    MULTIMEDIA,

    /** テキストのみ EPUB（TTS 読み上げ用）。 */
    TEXT_ONLY,
}

/** 変換リクエスト。 */
data class ConversionRequest(
    val url: String,
    val format: EpubFormat,
    val depth: Int,
)

/** 変換完了の結果。 */
data class ConversionResult(
    /** 保存した EPUB の content:// URI。 */
    val uri: String,
    /** 実際に保存されたファイル名（重複時は MediaStore が連番を付ける）。 */
    val displayName: String,
    /** 画面表示用の保存先（例: Download/DaisyDownloader/xxx.epub）。 */
    val location: String,
    val bookTitle: String,
    val format: EpubFormat,
    val chapterCount: Int,
    val failedAudioCount: Int,
    val skippedPageCount: Int,
    val warnings: List<String>,
)

/** 変換ジョブの状態。 */
sealed interface ConversionState {
    data object Idle : ConversionState

    data class Scanning(
        val pagesScanned: Int = 0,
        val audioFound: Int = 0,
        /** 探索フェーズ内の進捗（0..1）。 */
        val fraction: Float = 0f,
    ) : ConversionState

    /** 音声 EPUB を選んだが音声が 0 件だった。ユーザーの判断待ち。 */
    data class AwaitingAudioDecision(val request: ConversionRequest) : ConversionState

    data class Downloading(
        val completed: Int,
        val total: Int,
        val fraction: Float,
    ) : ConversionState

    data class Building(val format: EpubFormat) : ConversionState

    data class Saving(val format: EpubFormat) : ConversionState

    data class Completed(val result: ConversionResult) : ConversionState

    data class Failed(val message: String) : ConversionState
}

// 全体の進捗に対する各段階の割合。
// 探索 0〜25%、ダウンロード 25〜85%、EPUB 作成 85〜95%、保存 95〜100%。
private const val SCAN_WEIGHT = 0.25f
private const val DOWNLOAD_WEIGHT = 0.60f
private const val BUILD_PROGRESS = 0.85f
private const val SAVE_PROGRESS = 0.95f

/** 画面・通知に表示する全体の進捗（0..1）。 */
fun ConversionState.overallProgress(): Float = when (this) {
    is ConversionState.Scanning -> SCAN_WEIGHT * fraction.coerceIn(0f, 1f)
    is ConversionState.Downloading -> SCAN_WEIGHT + DOWNLOAD_WEIGHT * fraction.coerceIn(0f, 1f)
    is ConversionState.Building -> BUILD_PROGRESS
    is ConversionState.Saving -> SAVE_PROGRESS
    is ConversionState.Completed -> 1f
    else -> 0f
}

/** 全体の進捗を 0〜100 の整数パーセントで返す。 */
fun ConversionState.overallPercent(): Int =
    (overallProgress() * 100f).roundToInt().coerceIn(0, 100)
