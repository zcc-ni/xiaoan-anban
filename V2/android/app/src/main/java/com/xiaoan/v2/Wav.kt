package com.xiaoan.v2

import java.io.File

object Wav {
    fun writeWav(file: File, pcm: ByteArray, sampleRate: Int = 16000) {
        val header = ByteArray(44)
        putIntLE(header, 0, 0x46464952) // RIFF
        putIntLE(header, 4, 36 + pcm.size)
        putIntLE(header, 8, 0x45564157) // WAVE
        putIntLE(header, 12, 0x20746d66) // fmt
        putIntLE(header, 16, 16)
        putShortLE(header, 20, 1) // PCM
        putShortLE(header, 22, 1) // mono
        putIntLE(header, 24, sampleRate)
        putIntLE(header, 28, sampleRate * 2)
        putShortLE(header, 32, 2)
        putShortLE(header, 34, 16)
        putIntLE(header, 36, 0x61746164) // data
        putIntLE(header, 40, pcm.size)
        file.outputStream().use { out ->
            out.write(header)
            out.write(pcm)
        }
    }

    private fun putIntLE(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun putShortLE(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }
}
