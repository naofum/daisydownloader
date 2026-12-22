package com.github.naofum.daisydownloader.core.epub

import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Header
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * MP3 の総再生時間を求めるユーティリティ（androiddaisyreader の Mp3Duration と同じ方式）。
 * JLayer のフレームヘッダ走査のみを行い、デコードはしない。
 */
object Mp3Duration {

    /** @return 再生時間（秒）。読めない場合は 0.0 */
    @JvmStatic
    fun readSeconds(mp3File: File): Double {
        var bitstream: Bitstream? = null
        return try {
            bitstream = Bitstream(FileInputStream(mp3File))
            var totalMs = 0.0
            var header = readFrameSafe(bitstream)
            while (header != null) {
                totalMs += header.ms_per_frame()
                bitstream.closeFrame()
                header = readFrameSafe(bitstream)
            }
            totalMs / 1000.0
        } catch (e: IOException) {
            0.0
        } catch (e: Exception) {
            0.0
        } finally {
            try {
                bitstream?.close()
            } catch (ignored: Exception) {
                // クローズ失敗は無視
            }
        }
    }

    private fun readFrameSafe(bitstream: Bitstream): Header? {
        return try {
            bitstream.readFrame()
        } catch (e: Exception) {
            null
        }
    }
}
