package com.github.naofum.daisydownloader.core

import com.github.naofum.daisydownloader.core.epub.Mp3Duration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Mp3DurationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun readsDurationFromMpeg1Layer3Frames() {
        val frames = 10
        val file = tempFolder.newFile("test.mp3")
        file.writeBytes(syntheticMp3(frames))

        val seconds = Mp3Duration.readSeconds(file)
        // MPEG1 Layer III 44100Hz: 1 フレーム = 1152 samples = 26.122ms
        val expected = frames * 1152.0 / 44100.0
        assertEquals(expected, seconds, 0.01)
    }

    @Test
    fun invalidFileReturnsZero() {
        val file = tempFolder.newFile("invalid.mp3")
        file.writeBytes("not an mp3".toByteArray())
        assertEquals(0.0, Mp3Duration.readSeconds(file), 0.0001)
    }

    @Test
    fun emptyFileReturnsZero() {
        val file = tempFolder.newFile("empty.mp3")
        assertEquals(0.0, Mp3Duration.readSeconds(file), 0.0001)
    }

    companion object {
        /**
         * MPEG1 Layer III / 128kbps / 44100Hz / ステレオ / パディング無しのフレーム（417 バイト）を並べた合成 MP3。
         * テスト用に最小限のヘッダのみで構成する。
         */
        fun syntheticMp3(frames: Int): ByteArray {
            val frameSize = 417
            val bytes = ByteArray(frames * frameSize)
            for (i in 0 until frames) {
                val offset = i * frameSize
                bytes[offset] = 0xFF.toByte()
                bytes[offset + 1] = 0xFB.toByte()
                bytes[offset + 2] = 0x90.toByte()
                bytes[offset + 3] = 0x00
            }
            return bytes
        }
    }
}
