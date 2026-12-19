package com.xiaoan.v2

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 子女端后台接收服务（A30）：
 * - 前台服务 dataSync + 部分唤醒锁；只使用子女端配置（family token + 服务端地址），不加载老人 Token/GPT 密钥/原文；
 * - WS /api/v1/child/stream（Bearer family）：收到 inbox_changed 后拉取 I04；
 * - 首次连接/重连/收到广播后拉取 I04；WS 断开时每 3 秒轮询兜底、每 5 秒重连；
 * - 失败保留已知提醒与通知；按提醒 ID 独立通知（正常/紧急两个渠道）；跟进或移除时按 ID 取消；
 * - 停止/切角色时取消本服务已知通知并清理前台通知；不接触老人端原文/采集。
 */
class ChildService : Service() {
    companion object {
        const val ACTION_START = "com.xiaoan.v2.action.CHILD_START"
        const val ACTION_STOP = "com.xiaoan.v2.action.CHILD_STOP"
        const val POLL_MS = 3000L
        const val RECONNECT_MS = 5000L
        const val TICK_MS = 1000L

        @Volatile
        var running = false

        fun requestStop(context: Context) {
            try {
                context.startService(Intent(context, ChildService::class.java).setAction(ACTION_STOP))
            } catch (_: Exception) {
            }
        }
    }

    private lateinit var cfg: AppConfig
    private val mainHandler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val known = LinkedHashMap<String, InboxItem>()

    private var wsClient: OkHttpClient? = null
    private var webSocket: WebSocket? = null
    private var wsGen = 0
    private var wsConnected = false
    private var connectInFlight = false
    private var lastConnectAttempt = 0L
    private var lastPollAttempt = 0L
    private var pollInFlight = false
    private var refreshPending = false
    private var lastFetchError = ""
    private var wakeLock: PowerManager.WakeLock? = null

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            tick()
            mainHandler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopReceiving()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startReceiving()
                return START_NOT_STICKY
            }
            else -> {
                if (!running) stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun startReceiving() {
        if (running) return
        cfg = Config.loadChild(this)
        if (cfg.familyToken.isBlank()) {
            AppState.childRunning = false
            AppState.childStatus = "缺少子女端 Token"
            stopSelf()
            return
        }
        val notif = Notifications.serviceNotification(
            this, Notifications.CH_SERVICE_CHILD, "小安正在接收提醒", "后台接收中；有新提醒会通知，点击返回", ChildActivity::class.java
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    Notifications.CHILD_SERVICE_NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(Notifications.CHILD_SERVICE_NOTIF_ID, notif)
            }
        } catch (e: Exception) {
            AppState.childRunning = false
            AppState.childStatus = "前台接收服务启动失败：${e.message?.take(60)}"
            stopSelf()
            return
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xiaoan:v2-child").apply {
            setReferenceCounted(false)
            try { acquire(4 * 60 * 60 * 1000L) } catch (_: Exception) {}
        }
        running = true
        wsConnected = false
        connectInFlight = false
        pollInFlight = false
        refreshPending = false
        lastFetchError = ""
        lastConnectAttempt = 0L
        lastPollAttempt = 0L
        wsGen = 0
        known.clear()
        wsClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
        AppState.childRunning = true
        AppState.childWsConnected = false
        AppState.childKnownCount = 0
        AppState.childHasError = false
        AppState.childStatus = "接收中 · 连接中（轮询兜底） · 0 条提醒"
        mainHandler.removeCallbacks(ticker)
        mainHandler.post(ticker)
        pollInbox("start")
        connectWs()
    }

    private fun tick() {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        if (!wsConnected) {
            if (now - lastPollAttempt >= POLL_MS) pollInbox("poll")
            if (!connectInFlight && now - lastConnectAttempt >= RECONNECT_MS) connectWs()
        }
    }

    private fun connectWs() {
        if (!running || wsConnected || connectInFlight) return
        val url = try {
            Net.wsUrl(cfg)
        } catch (e: Exception) {
            lastFetchError = e.message?.take(50) ?: "WS 地址无效"
            updateStatus()
            return
        }
        val request = try {
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${cfg.familyToken.trim()}")
                .build()
        } catch (e: Exception) {
            lastFetchError = "WS 请求无效"
            updateStatus()
            return
        }
        val client = wsClient ?: return
        val gen = ++wsGen
        connectInFlight = true
        lastConnectAttempt = SystemClock.elapsedRealtime()
        updateStatus()
        try {
            val socket = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    mainHandler.post {
                        if (running && gen == wsGen) {
                            wsConnected = true
                            connectInFlight = false
                            lastFetchError = ""
                            updateStatus()
                            pollInbox("ws_open")
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    mainHandler.post {
                        if (running && gen == wsGen) handleWsMessage(text)
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    try { webSocket.close(1000, null) } catch (_: Exception) {}
                    mainHandler.post { onWsDown(gen) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    mainHandler.post { onWsDown(gen) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    try { response?.body?.close() } catch (_: Exception) {}
                    mainHandler.post { onWsDown(gen) }
                }
            })
            if (gen == wsGen) webSocket = socket else try { socket.cancel() } catch (_: Exception) {}
        } catch (_: Exception) {
            connectInFlight = false
            updateStatus()
        }
    }

    private fun onWsDown(gen: Int) {
        if (!running || gen != wsGen) return
        if (!wsConnected && !connectInFlight) return
        wsConnected = false
        connectInFlight = false
        webSocket = null
        lastConnectAttempt = SystemClock.elapsedRealtime()
        updateStatus()
    }

    private fun handleWsMessage(text: String) {
        val type = try {
            JSONObject(text).optString("type", "")
        } catch (_: Exception) {
            ""
        }
        if (type == "inbox_changed") {
            if (pollInFlight) refreshPending = true else pollInbox("ws_inbox_changed")
        }
    }

    private fun pollInbox(reason: String) {
        if (!running) return
        if (pollInFlight) {
            refreshPending = true
            return
        }
        pollInFlight = true
        lastPollAttempt = SystemClock.elapsedRealtime()
        val c = cfg
        io.execute {
            try {
                val items = Net.getInbox(c)
                mainHandler.post {
                    pollInFlight = false
                    if (!running) return@post
                    lastFetchError = ""
                    reconcile(items)
                    updateStatus()
                    if (refreshPending) {
                        refreshPending = false
                        pollInbox("coalesced_$reason")
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    pollInFlight = false
                    if (!running) return@post
                    refreshPending = false
                    lastFetchError = e.message?.take(60) ?: "网络错误"
                    updateStatus()
                }
            }
        }
    }

    /** 与已知提醒对账：新增/摘要或优先级变化才通知；跟进/移除按 ID 取消；其余不重复通知。 */
    private fun reconcile(items: List<InboxItem>) {
        val plan = InboxReconcile.plan(known, items)
        val byId = items.associateBy { it.id }
        for (id in plan.notifyIds) {
            val it = byId[id] ?: continue
            Notifications.showReminder(this, it.id, it.summary, it.priority, it.category)
        }
        for (id in plan.cancelIds) Notifications.cancelReminder(this, id)
        known.clear()
        for (it in items) known[it.id] = it
    }

    private fun updateStatus() {
        if (!running) return
        val base = when {
            wsConnected -> "WS 已连接"
            connectInFlight -> "连接中（3 秒轮询兜底）"
            else -> "WS 断开重连中（3 秒轮询兜底，5 秒重连）"
        }
        val err = if (lastFetchError.isNotBlank()) " · 拉取失败：${lastFetchError.take(50)}（保留上次）" else ""
        AppState.childRunning = true
        AppState.childWsConnected = wsConnected
        AppState.childKnownCount = known.size
        AppState.childHasError = lastFetchError.isNotBlank()
        AppState.childStatus = "接收中 · $base · ${known.size} 条提醒$err"
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun stopReceiving() {
        val wasRunning = running
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        wsGen++
        wsConnected = false
        connectInFlight = false
        try { webSocket?.close(1000, "stop") } catch (_: Exception) {}
        try { webSocket?.cancel() } catch (_: Exception) {}
        webSocket = null
        for (id in known.keys.toList()) Notifications.cancelReminder(this, id)
        known.clear()
        pollInFlight = false
        refreshPending = false
        releaseWakeLock()
        AppState.childRunning = false
        AppState.childWsConnected = false
        AppState.childKnownCount = 0
        AppState.childHasError = false
        if (wasRunning || AppState.childStatus.startsWith("接收中")) AppState.childStatus = "已停止"
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        val wasRunning = running
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        wsGen++
        wsConnected = false
        connectInFlight = false
        try { webSocket?.close(1000, "destroy") } catch (_: Exception) {}
        try { webSocket?.cancel() } catch (_: Exception) {}
        webSocket = null
        if (wasRunning) {
            for (id in known.keys.toList()) Notifications.cancelReminder(this, id)
            known.clear()
        }
        try { wsClient?.connectionPool?.evictAll() } catch (_: Exception) {}
        wsClient = null
        releaseWakeLock()
        io.shutdownNow()
        AppState.childRunning = false
        AppState.childWsConnected = false
        AppState.childKnownCount = 0
        AppState.childHasError = false
        if (wasRunning && AppState.childStatus.startsWith("接收中")) AppState.childStatus = "已停止"
        super.onDestroy()
    }
}
