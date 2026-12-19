package com.xiaoan.v2

import android.content.Context
import java.io.File
import java.io.IOException
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/** 16 kHz mono PCM. The language model is shared, recognizers are per utterance. */
object LocalSpeech {
    private const val DIR = "vosk-model-small-cn-0.22"
    private var model: Model? = null

    @Synchronized private fun load(ctx: Context): Model {
        model?.let { return it }
        val root = File(ctx.noBackupFilesDir, DIR)
        val ready = File(root, ".ready")
        fun copy(name: String, out: File) {
            val children = ctx.assets.list(name).orEmpty()
            if (children.isEmpty()) {
                ctx.assets.open(name).use { src -> out.outputStream().use { src.copyTo(it) } }
            } else {
                out.mkdirs()
                children.forEach { copy("$name/$it", File(out, it)) }
            }
        }
        if (!ready.exists()) copy(DIR, root)
        return Model(root.absolutePath).also {
            ready.createNewFile()
            model = it
        }
    }

    fun decode(ctx: Context, pcm: ByteArray): String {
        if (pcm.size < 3200) throw IOException("录音过短")
        val recognizer = Recognizer(load(ctx), 16000f)
        try {
            val text = StringBuilder()
            fun collect(json: String) {
                text.append(JSONObject(json).optString("text").trim().replace(Regex("(?<=[一-龥]) +(?=[一-龥])"), ""))
            }
            var offset = 0
            while (offset < pcm.size) {
                val end = minOf(offset + 8000, pcm.size)
                val piece = pcm.copyOfRange(offset, end)
                if (recognizer.acceptWaveForm(piece, piece.size)) collect(recognizer.result)
                offset = end
            }
            collect(recognizer.finalResult)
            return text.toString().trim().ifBlank { throw IOException("未识别到语音") }
        } finally {
            recognizer.close()
        }
    }
}
