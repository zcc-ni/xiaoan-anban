package com.xiaoan.v2

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 老人端前台服务（A-r4 强制真实模式）：
 * - 仅用户手动开始后采集真实麦克风（AudioRecord 16k/mono/16bit + VAD 切段 + 临时 WAV）；
 * - 配置或麦克风权限缺失时明确提示并停止，不启动录音；不提供样例/模拟路径，不自动启动；
 * - 每个语音段只调用一次用户配置的真实模型（不自动重试扣费）；失败显示“模型失败”，不伪装成功；
 * - 隐私：普通 OPEN 等 3 秒窗口；窗口内 DENY/RESOLVED 本机拦截；紧急立即发送事件摘要；
 *   创建回执未到时缓存关闭操作；后端失败用同一 eventId 自动重试（不发模型）；
 * - 本地：SQLite 完整转写/时间轴 + reminder_links + 每会话私有 Markdown；临时 WAV 处理完删除。
 */
class ElderService : Service() {
    companion object {
        const val ACTION_START = "com.xiaoan.v2.action.ELDER_START"
        const val ACTION_STOP = "com.xiaoan.v2.action.ELDER_STOP"
        const val SAMPLE_RATE = 16000
        private const val BLOCK = 1600 // 100ms @ 16kHz mono 16-bit
        private const val MAX_SEGMENT_BLOCKS = 150 // 15s
        private const val SILENCE_END_MS = 800
        private const val MIN_VOICE_FRAMES = 5 // 0.5s
        private const val PREROLL_FRAMES = 3 // 300ms
        private const val SEND_RETRY_MS = 2000L

        @Volatile
        var running = false

        fun requestStop(context: Context): Boolean {
            return try {
                context.startService(Intent(context, ElderService::class.java).setAction(ACTION_STOP))
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private data class PendingOpen(
        val eventId: String,
        val topic: String,
        val startedAt: String,
        val startMs: Long,
        val endMs: Long,
        val summary: String
    )

    private data class CloseReq(
        val eventId: String,
        val intent: String,
        val topic: String,
        val startedAt: String,
        val startMs: Long,
        val endMs: Long
    )

    private class InFlightOpen(val pending: PendingOpen, val attempts: Int = 0) {
        var queuedClose: CloseReq? = null
    }

    private class InFlightClose(val close: CloseReq, val targetReminderId: String, val attempts: Int = 0)

    private class InFlightUrgent(
        val eventId: String,
        val startedAt: String,
        val startMs: Long,
        val endMs: Long,
        val summary: String,
        val attempts: Int = 0
    )

    private lateinit var db: ElderDb
    private var cfg: AppConfig? = null
    private var sessionId: String = ""
    private var sessionStartElapsed: Long = 0L
    private var window: WindowPolicy = WindowPolicy()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val captureExec = Executors.newSingleThreadExecutor()
    private val processExec = Executors.newSingleThreadExecutor()
    private val normalSendExec = Executors.newSingleThreadExecutor()
    private val urgentSendExec = Executors.newCachedThreadPool()
    private val controlExec = Executors.newSingleThreadExecutor()

    @Volatile
    private var stopRequested = false
    @Volatile
    private var controlBusy = false
    @Volatile
    private var captureError: String? = null
    private var recorder: AudioRecord? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // 以下状态仅在主线程读写。
    private val pendingPayloads = LinkedHashMap<String, PendingOpen>()
    private val inFlightOpens = LinkedHashMap<String, InFlightOpen>()
    private val inFlightCloses = LinkedHashMap<String, InFlightClose>()
    private val inFlightUrgents = LinkedHashMap<String, InFlightUrgent>()
    private val activeNormal = LinkedHashMap<String, String>()

    override fun onCreate() {
        super.onCreate()
        db = ElderDb(this)
        Notifications.ensureChannels(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopGuard()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startGuard(GuardHandoff.resumeBase(intent))
                return START_NOT_STICKY
            }
            else -> {
                if (!running) stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun startGuard(resumeBaseElapsed: Long = 0L) {
        if (running) {
            GuardHandoff.onServiceStarted()
            return
        }
        val config = Config.loadElder(this)
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val missing = RealModeGate.missing(config, micGranted)
        if (missing.any) {
            // LIVE.md：配置或权限缺失时明确提示，不启动录音、不伪装运行。
            cfg = null
            AppState.lastError = RealModeGate.summary(missing)
            AppState.elderStatus = "配置或权限未完成"
            AppState.elderRunning = false
            AppState.elderStartedElapsed = 0L
            GuardHandoff.onResumeFailed()
            stopSelf()
            return
        }
        cfg = config
        val notif = Notifications.serviceNotification(
            this, Notifications.CH_SERVICE_ELDER, "小安正在守护", "后台真实语音守护中，点击返回", ElderActivity::class.java
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    Notifications.ELDER_SERVICE_NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(Notifications.ELDER_SERVICE_NOTIF_ID, notif)
            }
        } catch (e: Exception) {
            AppState.lastError = "前台服务启动失败：${e.message?.take(80)}"
            AppState.elderStatus = "启动失败"
            AppState.elderRunning = false
            GuardHandoff.onResumeFailed()
            stopSelf()
            return
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xiaoan:v2-elder").apply {
            setReferenceCounted(false)
            try { acquire(4 * 60 * 60 * 1000L) } catch (_: Exception) {}
        }

        stopRequested = false
        captureError = null
        sessionId = UUID.randomUUID().toString()
        val nowElapsed = SystemClock.elapsedRealtime()
        // 从问小安返回时沿用原来的守护起点，界面“已守护”计时连续、老人无感。
        sessionStartElapsed = if (resumeBaseElapsed in 1 until nowElapsed) resumeBaseElapsed else nowElapsed
        window = WindowPolicy()
        pendingPayloads.clear()
        inFlightOpens.clear()
        inFlightCloses.clear()
        inFlightUrgents.clear()
        activeNormal.clear()
        activeNormal.putAll(db.activeLinks())
        running = true
        GuardHandoff.onServiceStarted()
        AppState.elderRunning = true
        AppState.elderMode = "real"
        AppState.elderStartedElapsed = sessionStartElapsed
        AppState.elderStatus = "守护中"
        AppState.lastError = ""
        AppState.elderLastReport = "等待语音…"
        try { ConversationStore.writeSession(this, db, sessionId, active = true) } catch (_: Exception) {}
        captureExec.execute { captureLoop() }
        // 子女在老人发出需求后启动的 AI 控屏任务：由守护服务轮询接收（应用在后台也能工作）。
        controlExec.execute { screenControlPollLoop() }
    }

    /**
     * 轮询家庭后端：仅当老人此前通过“请家人帮我办”发出需求、子女随后点“让小安操作手机”时，
     * 后端才会返回一条已授权的控屏任务；老人端随即用 ScreenAgent 执行并回报结果。
     */
    private fun screenControlPollLoop() {
        while (running && !stopRequested) {
            try {
                val config = cfg
                if (config != null && config.elderToken.isNotBlank() &&
                    (config.serverBaseUrl.startsWith("http://") || config.serverBaseUrl.startsWith("https://"))
                ) {
                    val cmd = AssistRemote.pollScreenControl(config)
                    val requestId = cmd.optString("requestId", "")
                    if (requestId.isNotEmpty() && cmd.optString("state") == "RUNNING") {
                        val goal = cmd.optString("goal", "")
                        controlBusy = true
                        val result = try {
                            ScreenAgent.run(config, goal) { msg ->
                                AppState.elderLastReport = "小安操作屏幕：${msg.take(60)}"
                            }
                        } catch (_: Exception) {
                            ScreenResult("FAILED", "小安操作屏幕时出了问题，已停止。")
                        } finally {
                            controlBusy = false
                        }
                        val ackState = when (result.outcome) {
                            "DONE" -> "DONE"
                            "STOPPED", "HANDOVER" -> "STOPPED"
                            else -> "FAILED"
                        }
                        try {
                            AssistRemote.ackScreenControl(config, requestId, ackState, result.message.take(160))
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
            }
            var slept = 0
            while (running && !stopRequested && slept < 3000) {
                try {
                    Thread.sleep(250)
                } catch (_: InterruptedException) {
                    return
                }
                slept += 250
            }
        }
    }

    private fun captureLoop() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = max(minBuf, BLOCK * 2 * 4)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize
            )
        } catch (e: Exception) {
            reportCaptureFailure("创建录音器失败：${e.message}")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            try { rec.release() } catch (_: Exception) {}
            reportCaptureFailure("录音器未初始化（可能被占用）")
            return
        }
        recorder = rec
        try {
            rec.startRecording()
        } catch (e: Exception) {
            try { rec.release() } catch (_: Exception) {}
            recorder = null
            reportCaptureFailure("开始录音失败：${e.message}")
            return
        }
        if (stopRequested) {
            try { rec.stop() } catch (_: Exception) {}
            try { rec.release() } catch (_: Exception) {}
            recorder = null
            return
        }

        val buf = ShortArray(BLOCK)
        val preRoll = ArrayDeque<ByteArray>()
        val seg = ByteArrayOutputStream()
        var inSpeech = false
        var voiceFrames = 0
        var silenceMs = 0
        var totalBlocks = 0
        var noise = 0.0
        var segStartMs = 0L
        var segStartWallMs = 0L

        try {
            while (!stopRequested) {
                val n = rec.read(buf, 0, BLOCK)
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE) break
                    continue
                }
                if (controlBusy) {
                    // 小安正在替老人操作屏幕：丢弃这段音频，不转写、不调用模型。
                    inSpeech = false
                    seg.reset()
                    preRoll.clear()
                    voiceFrames = 0
                    silenceMs = 0
                    totalBlocks = 0
                    continue
                }
                val bytes = shortArrayToBytes(buf, n)
                var sum = 0.0
                for (i in 0 until n) {
                    val v = buf[i].toDouble()
                    sum += v * v
                }
                val rms = sqrt(sum / n)
                val now = SystemClock.elapsedRealtime()
                if (!inSpeech) {
                    noise = if (noise == 0.0) rms else noise * 0.97 + rms * 0.03
                }
                val threshold = max(500.0, noise * 2.5)
                val isVoice = rms > threshold

                if (!inSpeech) {
                    if (preRoll.size >= PREROLL_FRAMES) preRoll.removeFirst()
                    preRoll.addLast(bytes)
                    if (isVoice && n >= BLOCK / 2) {
                        inSpeech = true
                        seg.reset()
                        preRoll.forEach { seg.write(it) }
                        voiceFrames = 1
                        silenceMs = 0
                        totalBlocks = preRoll.size
                        segStartMs = (now - totalBlocks * 100L - sessionStartElapsed).coerceAtLeast(0L)
                        segStartWallMs = System.currentTimeMillis() - totalBlocks * 100L
                    }
                } else {
                    seg.write(bytes)
                    totalBlocks += 1
                    if (isVoice) {
                        voiceFrames += 1
                        silenceMs = 0
                    } else {
                        silenceMs += 100
                    }
                    if (silenceMs >= SILENCE_END_MS || totalBlocks >= MAX_SEGMENT_BLOCKS) {
                        if (voiceFrames >= MIN_VOICE_FRAMES) {
                            val pcm = seg.toByteArray()
                            val startMs = segStartMs
                            val endMs = startMs + (pcm.size.toLong() / 2L * 1000L / SAMPLE_RATE)
                            val startedAt = isoUtc(segStartWallMs)
                            val eventId = UUID.randomUUID().toString()
                            val sid = sessionId
                            val file = File(cacheDir, "seg_$eventId.wav")
                            try {
                                Wav.writeWav(file, pcm, SAMPLE_RATE)
                                processExec.execute {
                                    processAudioSegment(sid, eventId, startedAt, startMs, endMs, file)
                                }
                            } catch (e: Exception) {
                                reportCaptureFailure("临时音频写入失败：${e.message}")
                            }
                        }
                        inSpeech = false
                        seg.reset()
                        preRoll.clear()
                        voiceFrames = 0
                        silenceMs = 0
                        totalBlocks = 0
                    }
                }
            }
        } catch (e: Exception) {
            if (!stopRequested) reportCaptureFailure("录音循环异常：${e.message}")
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            try { rec.release() } catch (_: Exception) {}
            if (recorder === rec) recorder = null
            if (!stopRequested) reportCaptureFailure("录音循环已中断")
        }
    }

    private fun reportCaptureFailure(message: String) {
        captureError = message
        mainHandler.post {
            if (!running) return@post
            failGuard(message)
        }
    }

    private fun processAudioSegment(
        sid: String, eventId: String, startedAt: String, startMs: Long, endMs: Long, file: File
    ) {
        try {
            val config = cfg ?: throw IOException("配置缺失")
            // LIVE.md：每段只调用一次真实模型，不做自动重试或批量调用，避免重复扣费。
            val pcm = file.inputStream().use {
                if (it.skip(44) != 44L) throw IOException("录音不完整")
                it.readBytes()
            }
            val text = LocalSpeech.decode(applicationContext, pcm)
            if (!running || stopRequested) return
            val result = Gpt.analyzeSpeech(config, text, startMs, endMs)
            mainHandler.post {
                if (running) handleAnalysis(eventId, sid, startedAt, startMs, endMs, result.lines, result.raw, "real")
            }
        } catch (e: Exception) {
            val msg = (e.message ?: "模型调用失败").take(140)
            mainHandler.post {
                if (running) handleModelFailure(eventId, sid, startedAt, startMs, endMs, msg, "real")
            }
        } finally {
            try { file.delete() } catch (_: Exception) {}
        }
    }

    private fun handleModelFailure(
        eventId: String, sid: String, startedAt: String, startMs: Long, endMs: Long,
        message: String, source: String
    ) {
        if (!running) return
        val msg = "模型失败：${message.take(140)}"
        db.insertFailureSegment(eventId, sid, startedAt, startMs, endMs, msg, source)
        AppState.lastError = msg
        AppState.elderLastReport = "模型失败，未上报（未识别）"
        writeSession()
    }

    private fun handleAnalysis(
        eventId: String, sid: String, startedAt: String, startMs: Long, endMs: Long,
        lines: List<TranscriptLine>, raw: RawAnalysis, source: String
    ) {
        if (!running) return
        val kind = PrivacyPolicy.classify(raw)
        val eventSummary = PrivacyPolicy.summaryFor(kind, lines.joinToString("，") { it.text })
        val initialOutcome = when (kind) {
            PrivacyPolicy.EventKind.NORMAL_OPEN -> "pending_window"
            PrivacyPolicy.EventKind.URGENT -> "sending_urgent"
            PrivacyPolicy.EventKind.RESOLVED, PrivacyPolicy.EventKind.DENY -> "processing_close"
            PrivacyPolicy.EventKind.IGNORE -> "ignored"
        }
        val initialNote = when (kind) {
            PrivacyPolicy.EventKind.NORMAL_OPEN -> "普通提醒等待 3 秒确认窗口；事件摘要外发"
            PrivacyPolicy.EventKind.URGENT -> "紧急求助不等待窗口；立即发送事件摘要"
            PrivacyPolicy.EventKind.RESOLVED, PrivacyPolicy.EventKind.DENY -> "处理关闭/撤销请求"
            PrivacyPolicy.EventKind.IGNORE -> "模型判断无需提醒；不外发"
        }
        db.insertNewSegment(
            eventId, sid, startedAt, startMs, endMs,
            raw.topic.trim().uppercase(), raw.intent.trim().uppercase(), raw.priority.trim().uppercase(),
            initialOutcome, eventSummary, initialNote, source, lines
        )

        when (kind) {
            PrivacyPolicy.EventKind.NORMAL_OPEN -> {
                val now = System.currentTimeMillis()
                window.add(eventId, "REPAIR", now)
                pendingPayloads[eventId] = PendingOpen(eventId, "REPAIR", startedAt, startMs, endMs, eventSummary)
                mainHandler.postDelayed({ onPendingTimer(eventId) }, PrivacyPolicy.WINDOW_MS)
                AppState.lastError = ""
                AppState.elderLastReport = "待发送（3 秒确认窗口）eventId=${eventId.take(8)}"
                writeSession()
            }
            PrivacyPolicy.EventKind.URGENT -> {
                AppState.lastError = ""
                startUrgentSend(eventId, startedAt, startMs, endMs, eventSummary)
            }
            PrivacyPolicy.EventKind.RESOLVED, PrivacyPolicy.EventKind.DENY -> {
                val intent = if (kind == PrivacyPolicy.EventKind.RESOLVED) "RESOLVED" else "DENY"
                handleCloseAnalysis(eventId, startedAt, startMs, endMs, intent)
            }
            PrivacyPolicy.EventKind.IGNORE -> {
                AppState.lastError = ""
                AppState.elderLastReport = "无需提醒（IGNORE），未外发"
                writeSession()
            }
        }
    }

    private fun onPendingTimer(eventId: String) {
        if (!running) return
        val pending = pendingPayloads[eventId] ?: return
        val deadline = window.deadlineFor(eventId) ?: return
        val now = System.currentTimeMillis()
        if (now < deadline) {
            mainHandler.postDelayed({ onPendingTimer(eventId) }, deadline - now)
            return
        }
        window.remove(eventId)
        pendingPayloads.remove(eventId)
        startOpenSend(pending)
    }

    private fun startOpenSend(pending: PendingOpen) {
        if (inFlightOpens.containsKey(pending.eventId)) return
        val inf = InFlightOpen(pending)
        inFlightOpens[pending.eventId] = inf
        db.updateOutcome(pending.eventId, "sending_open", "3 秒窗口结束，正在上报事件摘要")
        AppState.elderLastReport = "正在上报修灯提醒…"
        submitOpen(inf)
    }

    private fun submitOpen(inf: InFlightOpen) {
        val p = inf.pending
        val config = cfg
        if (config == null) {
            onOpenFailure(p.eventId, IOException("配置缺失"))
            return
        }
        val request = VoiceReportRequest(
            eventId = p.eventId,
            sessionId = sessionId,
            needReminder = true,
            topic = "REPAIR",
            intent = "OPEN",
            priority = "NORMAL",
            summary = p.summary
        )
        val segment = ReportSegment(p.startedAt, p.startMs, p.endMs)
        normalSendExec.execute {
            try {
                val res = Net.postVoiceReport(config, request, segment)
                mainHandler.post { if (running) onOpenResult(p.eventId, res) }
            } catch (e: Exception) {
                mainHandler.post { if (running) onOpenFailure(p.eventId, e) }
            }
        }
    }

    private fun onOpenResult(eventId: String, result: VoiceReportResult) {
        if (!running) return
        val inf = inFlightOpens.remove(eventId) ?: return
        val p = inf.pending
        if ((result.result == "CREATED" || result.result == "DUPLICATE") && result.reminderId != null) {
            val reminderId = result.reminderId
            activeNormal[reminderId] = "REPAIR"
            db.upsertLink(reminderId, eventId, "REPAIR", "ACTIVE")
            AppState.elderLastReminderId = reminderId
            val outcome = if (result.result == "DUPLICATE") "sent_duplicate" else "sent_created"
            db.updateOutcomeAndSummary(eventId, outcome, p.summary, "后端已接收 reminderId=$reminderId")
            AppState.lastError = ""
            AppState.elderLastReport = "已上报修灯提醒（${result.result}）reminderId=$reminderId"
            writeSession()
            val queued = inf.queuedClose
            if (queued != null) {
                AppState.elderLastReport = "已上报修灯提醒；正在按目标 ID 撤销…"
                startCloseSend(queued, reminderId)
            }
        } else {
            db.updateOutcome(eventId, "backend_ignored", "后端返回 ${result.result}，未创建提醒")
            AppState.elderLastReport = "后端未创建提醒：${result.result}"
            val queued = inf.queuedClose
            if (queued != null) {
                db.updateOutcome(queued.eventId, "local_blocked_no_reminder", "原提醒未创建，无需外发撤销")
            }
            writeSession()
        }
    }

    private fun onOpenFailure(eventId: String, error: Exception) {
        if (!running) return
        val inf = inFlightOpens[eventId] ?: return
        val next = InFlightOpen(inf.pending, inf.attempts + 1).also { it.queuedClose = inf.queuedClose }
        inFlightOpens[eventId] = next
        val msg = error.message?.take(100) ?: "网络错误"
        db.updateOutcome(eventId, "send_failed_retrying", "上报失败，${SEND_RETRY_MS / 1000} 秒后用同一 eventId 重试（第 ${next.attempts} 次）")
        AppState.lastError = "上报失败：$msg（将自动重试，同一 eventId）"
        AppState.elderLastReport = "修灯提醒待重试（第 ${next.attempts} 次，eventId=${eventId.take(8)}）"
        writeSession()
        mainHandler.postDelayed({
            if (running && inFlightOpens.containsKey(eventId)) {
                inFlightOpens[eventId]?.let { submitOpen(it) }
            }
        }, SEND_RETRY_MS)
    }

    private fun handleCloseAnalysis(
        eventId: String, startedAt: String, startMs: Long, endMs: Long, intent: String
    ) {
        // 1) 3 秒窗口内：同一 topic 未外发的普通 OPEN 本机拦截，不发送任何上报。
        val removed = window.cancelTopic("REPAIR")
        if (removed.isNotEmpty()) {
            for (held in removed) {
                pendingPayloads.remove(held.eventId)
                db.updateOutcome(held.eventId, "local_blocked", "3 秒窗口内被拒绝/修好，本机拦截未外发")
            }
            db.updateOutcome(eventId, "local_blocked", "窗口内拦截：${if (intent == "DENY") "拒绝" else "修好"}未向子女端外发")
            AppState.lastError = ""
            AppState.elderLastReport = "本机拦截：窗口内${if (intent == "DENY") "拒绝" else "修好"}，未上报"
            writeSession()
            return
        }

        // 2) 普通 OPEN 正在上报/等待创建回执：缓存关闭操作，收到 reminderId 后按目标 ID 撤销。
        val inFlightForTopic = inFlightOpens.values.filter { it.pending.topic == "REPAIR" }
        if (inFlightForTopic.size == 1) {
            val inf = inFlightForTopic[0]
            if (inf.queuedClose == null) {
                inf.queuedClose = CloseReq(eventId, intent, "REPAIR", startedAt, startMs, endMs)
                db.updateOutcome(eventId, "queued_after_create", "创建回执未到，已缓存 $intent；回执到达后按目标 ID 撤销")
                AppState.elderLastReport = "已缓存${if (intent == "DENY") "拒绝" else "修好"}，等待创建回执…"
                writeSession()
                return
            }
            db.updateOutcome(eventId, "ambiguous_no_send", "已有撤销操作排队；不重复处理")
            AppState.elderLastReport = "已有操作排队，未重复外发"
            writeSession()
            return
        }
        if (inFlightForTopic.size > 1) {
            db.updateOutcome(eventId, "ambiguous_no_send", "多条修灯提醒仍在创建中，未猜测目标")
            AppState.elderLastReport = "多条提醒创建中，未自动撤销"
            writeSession()
            return
        }

        // 3) 已外发且存在唯一活动普通提醒：带 targetReminderId 关闭/撤销；0 条或多条不外发。
        val selection = TargetPolicy.selectSingle(activeNormal, "REPAIR")
        if (selection.count == 1 && selection.reminderId != null) {
            val req = CloseReq(eventId, intent, "REPAIR", startedAt, startMs, endMs)
            startCloseSend(req, selection.reminderId)
        } else if (selection.count == 0) {
            db.updateOutcome(eventId, "no_target", "没有可关闭的活动普通提醒，未外发")
            AppState.elderLastReport = "没有可撤销的活动提醒，未外发"
            writeSession()
        } else {
            db.updateOutcome(eventId, "ambiguous_no_send", "存在 ${selection.count} 条活动普通提醒，未猜测/不批量，请明确目标")
            AppState.elderLastReport = "多条活动提醒（${selection.count} 条），未自动撤销"
            writeSession()
        }
    }

    private fun startCloseSend(close: CloseReq, targetReminderId: String) {
        if (inFlightCloses.containsKey(close.eventId)) return
        val inf = InFlightClose(close, targetReminderId)
        inFlightCloses[close.eventId] = inf
        db.updateOutcome(close.eventId, "sending_close", "正在按目标 ID $targetReminderId 执行 ${close.intent}")
        AppState.elderLastReport = "正在${if (close.intent == "RESOLVED") "关闭" else "撤销"}提醒（目标 ${targetReminderId.take(8)}…）"
        submitClose(inf)
    }

    private fun submitClose(inf: InFlightClose) {
        val config = cfg
        if (config == null) {
            onCloseFailure(inf.close.eventId, IOException("配置缺失"))
            return
        }
        val c = inf.close
        val request = VoiceReportRequest(
            eventId = c.eventId,
            sessionId = sessionId,
            needReminder = false,
            topic = "REPAIR",
            intent = c.intent,
            priority = "NORMAL",
            summary = "",
            targetReminderId = inf.targetReminderId
        )
        val segment = ReportSegment(c.startedAt, c.startMs, c.endMs)
        normalSendExec.execute {
            try {
                val res = Net.postVoiceReport(config, request, segment)
                mainHandler.post { if (running) onCloseResult(c.eventId, res) }
            } catch (e: Exception) {
                mainHandler.post { if (running) onCloseFailure(c.eventId, e) }
            }
        }
    }

    private fun onCloseResult(closeEventId: String, result: VoiceReportResult) {
        if (!running) return
        val inf = inFlightCloses.remove(closeEventId) ?: return
        val target = inf.targetReminderId
        val c = inf.close
        val res = result.result
        when (res) {
            "RESOLVED", "REVOKED", "DUPLICATE" -> {
                activeNormal.remove(target)
                db.updateLinkStatus(target, "CLOSED")
                db.updateOutcome(closeEventId, if (res == "DUPLICATE") "sent_duplicate" else if (res == "RESOLVED") "sent_resolved" else "sent_revoked", "后端已处理：$res，target=$target")
                AppState.lastError = ""
                AppState.elderLastReport = "已${if (c.intent == "RESOLVED") "关闭" else "撤销"}提醒（$res）"
            }
            else -> {
                activeNormal.remove(target)
                db.updateLinkStatus(target, "CLOSED_OR_IGNORED")
                db.updateOutcome(closeEventId, "backend_ignored", "后端返回 $res（目标已关闭或不可撤销），未批量")
                AppState.elderLastReport = "后端返回 $res，未自动撤销"
            }
        }
        writeSession()
    }

    private fun onCloseFailure(closeEventId: String, error: Exception) {
        if (!running) return
        val inf = inFlightCloses[closeEventId] ?: return
        val next = InFlightClose(inf.close, inf.targetReminderId, inf.attempts + 1)
        inFlightCloses[closeEventId] = next
        val msg = error.message?.take(100) ?: "网络错误"
        db.updateOutcome(closeEventId, "send_failed_retrying", "关闭/撤销上报失败，${SEND_RETRY_MS / 1000} 秒后同一 eventId 重试")
        AppState.lastError = "关闭/撤销上报失败：$msg（将自动重试，同一 eventId）"
        writeSession()
        mainHandler.postDelayed({
            if (running && inFlightCloses.containsKey(closeEventId)) {
                inFlightCloses[closeEventId]?.let { submitClose(it) }
            }
        }, SEND_RETRY_MS)
    }

    private fun startUrgentSend(eventId: String, startedAt: String, startMs: Long, endMs: Long, summary: String) {
        if (inFlightUrgents.containsKey(eventId)) return
        val inf = InFlightUrgent(eventId, startedAt, startMs, endMs, summary)
        inFlightUrgents[eventId] = inf
        db.updateOutcomeAndSummary(eventId, "sending_urgent", summary, "紧急求助：立即发送事件摘要")
        AppState.elderLastReport = "正在立即发送安全求助…"
        submitUrgent(inf)
    }

    private fun submitUrgent(inf: InFlightUrgent) {
        val config = cfg
        if (config == null) {
            onUrgentFailure(inf.eventId, IOException("配置缺失"))
            return
        }
        val request = VoiceReportRequest(
            eventId = inf.eventId,
            sessionId = sessionId,
            needReminder = true,
            topic = "URGENT",
            intent = "ALERT",
            priority = "URGENT",
            summary = inf.summary
        )
        val segment = ReportSegment(inf.startedAt, inf.startMs, inf.endMs)
        urgentSendExec.execute {
            try {
                val res = Net.postVoiceReport(config, request, segment)
                mainHandler.post { if (running) onUrgentResult(inf.eventId, res) }
            } catch (e: Exception) {
                mainHandler.post { if (running) onUrgentFailure(inf.eventId, e) }
            }
        }
    }

    private fun onUrgentResult(eventId: String, result: VoiceReportResult) {
        if (!running) return
        val inf = inFlightUrgents.remove(eventId) ?: return
        if (result.result == "CREATED" || result.result == "DUPLICATE") {
            db.updateOutcomeAndSummary(eventId, "sent_created", inf.summary, "安全求助已由后端接收 reminderId=${result.reminderId ?: "-"}")
            AppState.lastError = ""
            AppState.elderLastReport = "已立即发送安全求助（${result.result}）"
        } else {
            db.updateOutcome(eventId, "backend_ignored", "后端返回 ${result.result}")
            AppState.elderLastReport = "安全求助上报未成功：${result.result}"
        }
        writeSession()
    }

    private fun onUrgentFailure(eventId: String, error: Exception) {
        if (!running) return
        val inf = inFlightUrgents[eventId] ?: return
        val next = InFlightUrgent(inf.eventId, inf.startedAt, inf.startMs, inf.endMs, inf.summary, inf.attempts + 1)
        inFlightUrgents[eventId] = next
        val msg = error.message?.take(100) ?: "网络错误"
        db.updateOutcome(eventId, "send_failed_retrying", "紧急求助上报失败，${SEND_RETRY_MS / 1000} 秒后同一 eventId 重试（第 ${next.attempts} 次）")
        AppState.lastError = "上报失败：$msg（安全求助将自动重试，同一 eventId）"
        AppState.elderLastReport = "安全求助待重试（第 ${next.attempts} 次）"
        writeSession()
        mainHandler.postDelayed({
            if (running && inFlightUrgents.containsKey(eventId)) {
                inFlightUrgents[eventId]?.let { submitUrgent(it) }
            }
        }, SEND_RETRY_MS)
    }

    private fun failGuard(message: String) {
        if (!running) return
        AppState.lastError = message
        stopGuard("失败：${message.take(36)}")
    }

    private fun stopGuard(finalStatus: String = "已暂停") {
        val wasRunning = running
        if (controlBusy) ScreenControl.requestStop()
        running = false
        stopRequested = true
        mainHandler.removeCallbacksAndMessages(null)
        if (wasRunning) {
            for (p in pendingPayloads.values) {
                db.updateOutcome(p.eventId, "stopped_before_send", "守护停止，3 秒窗口未完成，未外发")
            }
            for (inf in inFlightOpens.values) {
                db.updateOutcome(inf.pending.eventId, "stopped_while_sending", "守护停止，上报未确认")
                inf.queuedClose?.let { db.updateOutcome(it.eventId, "stopped_before_close", "守护停止，撤销未外发") }
            }
            for (inf in inFlightCloses.values) {
                db.updateOutcome(inf.close.eventId, "stopped_while_sending", "守护停止，关闭/撤销未确认")
            }
            for (inf in inFlightUrgents.values) {
                db.updateOutcome(inf.eventId, "stopped_while_sending", "守护停止，紧急上报未确认")
            }
            try { ConversationStore.writeSession(this, db, sessionId, active = false) } catch (_: Exception) {}
        }
        pendingPayloads.clear()
        inFlightOpens.clear()
        inFlightCloses.clear()
        inFlightUrgents.clear()
        window = WindowPolicy()
        try { recorder?.stop() } catch (_: Exception) {}
        releaseWakeLock()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        AppState.elderRunning = false
        AppState.elderMode = ""
        AppState.elderStartedElapsed = 0L
        AppState.elderStatus = finalStatus
        stopSelf()
    }

    private fun writeSession() {
        try {
            if (sessionId.isNotEmpty()) ConversationStore.writeSession(this, db, sessionId, active = running)
        } catch (_: Exception) {
        }
    }

    private fun shortArrayToBytes(buf: ShortArray, n: Int): ByteArray {
        val out = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = buf[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun isoUtc(ms: Long): String {
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(ms))
    }

    override fun onDestroy() {
        running = false
        stopRequested = true
        mainHandler.removeCallbacksAndMessages(null)
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        releaseWakeLock()
        captureExec.shutdownNow()
        processExec.shutdownNow()
        normalSendExec.shutdownNow()
        urgentSendExec.shutdownNow()
        controlExec.shutdownNow()
        AppState.elderRunning = false
        AppState.elderStartedElapsed = 0L
        try { db.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
