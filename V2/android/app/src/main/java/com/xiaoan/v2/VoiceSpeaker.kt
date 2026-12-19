package com.xiaoan.v2

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * 小安语音回答：调用系统 TextToSpeech（中文）把回答念出来。
 * - 所有回调都切回主线程；初始化未完成时先记下待播内容，就绪后自动播放；
 * - 手机没有可用中文语音引擎时通过 onUnavailable 回调告知，由页面决定降级显示；
 * - stop() 立即停止当前播放，之后不会再触发完成回调。
 */
class VoiceSpeaker(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var pendingSpeak: String? = null
    private var pendingDone: (() -> Unit)? = null
    private var pendingError: ((String) -> Unit)? = null
    private var nextId = 0
    private var activeId: String? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post { onInit(status) }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                main.post {
                    if (utteranceId != null && utteranceId == activeId) {
                        activeId = null
                        val cb = pendingDone
                        pendingDone = null
                        pendingError = null
                        cb?.invoke()
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post { failUtterance(utteranceId) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                main.post { failUtterance(utteranceId) }
            }
        })
    }

    private fun failUtterance(utteranceId: String?) {
        if (utteranceId != null && utteranceId == activeId) {
            activeId = null
            val cb = pendingError
            pendingDone = null
            pendingError = null
            cb?.invoke("语音播放失败")
        }
    }

    private fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val engine = tts
            if (engine != null) {
                try {
                    var r = engine.setLanguage(Locale.CHINA)
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        r = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                    }
                    ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                    engine.setSpeechRate(0.95f)
                    engine.setPitch(1.0f)
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                } catch (_: Exception) {
                    ready = false
                }
            }
        }
        if (!ready) {
            failed = true
            pendingSpeak = null
            val cb = pendingError
            pendingDone = null
            pendingError = null
            cb?.invoke("手机没有可用的中文语音引擎")
            return
        }
        val text = pendingSpeak
        pendingSpeak = null
        val engine = tts
        if (text != null && engine != null) doSpeak(engine, text)
    }

    private fun doSpeak(engine: TextToSpeech, text: String) {
        val id = "xiaoan-say-${++nextId}"
        activeId = id
        val result = try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (result != TextToSpeech.SUCCESS) {
            activeId = null
            val cb = pendingError
            pendingDone = null
            pendingError = null
            cb?.invoke("语音播放失败")
        }
    }

    /** 在主线程调用：朗读 text，完成后回调 onDone（主线程）；引擎不可用时回调 onUnavailable。 */
    fun speak(text: String, onDone: () -> Unit, onUnavailable: (String) -> Unit) {
        val clean = text.trim().take(1500)
        if (clean.isEmpty()) {
            onDone()
            return
        }
        pendingDone = onDone
        pendingError = onUnavailable
        val engine = tts
        if (engine != null && ready) {
            doSpeak(engine, clean)
        } else if (failed) {
            pendingDone = null
            pendingError = null
            onUnavailable("语音播报暂时不可用")
        } else {
            pendingSpeak = clean
        }
    }

    /** 立即停止播放；不触发完成/失败回调。 */
    fun stop() {
        activeId = null
        pendingSpeak = null
        pendingDone = null
        pendingError = null
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ready = false
    }
}
