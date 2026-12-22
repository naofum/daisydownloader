package com.github.naofum.daisydownloader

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
