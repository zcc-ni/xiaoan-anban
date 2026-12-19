package com.xiaoan.v2

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * 家人协助（无协助码）：
 * - 老人端：写下需要家人帮什么 → “把需求发给家人”（老人也可在首页问小安后点“请家人帮我办这件事”）；
 * - 子女端：直接看到老人发来的需求，点“让小安操作手机”启动老人手机上的 AI 控屏，并查看进度/结果；
 * - 只有老人主动发出需求后，子女端才会出现可启动的记录；不需要任何协助码。
 */
class AssistActivity : Activity() {
    private val elder by lazy { intent.getBooleanExtra("elder", false) }
    private val cfg by lazy { if (elder) Config.loadElder(this) else Config.loadChild(this) }
    private val token by lazy { if (elder) cfg.elderToken else cfg.familyToken }
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var loading = false
    private var message = ""
    private var items: JSONArray? = null
    private var sentNote = ""
    private var input: EditText? = null
    private lateinit var column: LinearLayout
    private val screenPoll = Runnable {
        val list = items ?: return@Runnable
        for (i in 0 until list.length()) {
            val it = list.optJSONObject(i) ?: continue
            val st = it.optString("state")
            val rid = it.optString("requestId")
            if (rid.isNotEmpty() && (st == "STARTED" || st == "RUNNING")) {
                pollScreenStatus(rid)
                break
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val pad = Ui.dp(this, 20)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad * 2)
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.PAPER)
            addView(column)
        })
        render()
    }

    override fun onResume() {
        super.onResume()
        active = true
        if (!elder && token.isNotBlank()) loadList()
    }

    override fun onPause() {
        active = false
        handler.removeCallbacks(screenPoll)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(screenPoll)
        super.onDestroy()
    }

    private fun label(value: String, size: Float = 17f, color: Int = Ui.INK, bold: Boolean = size >= 21f) {
        column.addView(Ui.text(this, value, size, color, bold = bold, lineSpacing = 1.4f).apply {
            setPadding(0, 10, 0, 20)
        })
    }

    private fun button(title: String, secondary: Boolean = false, action: () -> Unit) {
        val view = Ui.primaryButton(this, title, if (secondary) Ui.TEAL_SOFT else Ui.TEAL, if (secondary) Ui.TEAL_DEEP else Ui.WHITE)
        view.setOnClickListener { if (!loading) action() }
        column.addView(view)
        Ui.margin(view, 0, 6, 0, 6, this)
    }

    private fun render() {
        handler.removeCallbacks(screenPoll)
        column.removeAllViews()
        label(if (elder) "家人协助" else "请小安帮忙", 27f)
        if (elder) renderElder() else renderChild()
        button("返回首页", true) { finish() }
    }

    private fun renderElder() {
        label("说说需要家人帮什么。发出后家人会收到这条需求，可以直接让小安帮忙操作手机。不需要协助码。", 16f, Ui.MUTED, bold = false)
        if (token.isBlank()) {
            label("请先在设置里填写服务地址和老人端 Token。", 16f, Ui.RED_DEEP, bold = false)
            return
        }
        if (message.isNotEmpty()) label(message, 16f, 0xFF973B25.toInt(), bold = false)
        if (sentNote.isNotEmpty()) label(sentNote, 17f, Ui.TEAL_DEEP, bold = true)
        val edit = input ?: EditText(this).apply {
            hint = "例如：帮我把无线网络打开"
            inputType = InputType.TYPE_CLASS_TEXT
            filters = arrayOf(android.text.InputFilter.LengthFilter(200))
            textSize = 18f
        }.also { input = it }
        column.addView(edit)
        Ui.margin(edit, 0, 4, 0, 12, this)
        label("只发送你写下的这句话；家人只会看到这条需求，看不到完整对话记录。", 14f, Ui.MUTED, bold = false)
        button("把需求发给家人") { sendRequest() }
        label("如果小安不能直接完成（例如需要家人决定或协助），也可以先问小安，再点“请家人帮我办这件事”。", 14f, Ui.MUTED, bold = false)
    }

    private fun renderChild() {
        label("老人发来的需求会显示在下面。老人发出需求后，你可以直接启动小安操作老人的手机；不需要任何协助码。", 16f, Ui.MUTED, bold = false)
        if (token.isBlank()) {
            label("请先在设置里填写服务地址和家人端 Token。", 16f, Ui.RED_DEEP, bold = false)
            return
        }
        if (message.isNotEmpty()) label(message, 16f, 0xFF973B25.toInt(), bold = false)
        if (sentNote.isNotEmpty()) label(sentNote, 17f, Ui.TEAL_DEEP, bold = true)
        if (loading && items == null) {
            label("正在读取老人发来的需求…", 16f, Ui.MUTED, bold = false)
        }
        val list = items
        if (list != null) {
            if (list.length() == 0) {
                label("还没有老人发来的需求。老人需要先在小安首页说需求并点“请家人帮我办这件事”，或在“家人协助”页把需求发给家人，这里才会出现。", 16f, Ui.MUTED, bold = false)
            } else {
                for (i in 0 until list.length()) {
                    val it = list.optJSONObject(i) ?: continue
                    val rid = it.optString("requestId")
                    val text = it.optString("text")
                    val st = it.optString("state")
                    val note = it.optString("note")
                    label("“$text”", 20f, Ui.INK, bold = true)
                    when (st) {
                        "ELDER_REQUESTED" -> {
                            label("老人已向家人发出需求，等待你启动小安去操作手机。", 15f, Ui.MUTED, bold = false)
                            button("让小安操作手机") { startScreenControl(rid) }
                        }
                        "STARTED", "RUNNING" -> label("小安正在老人的手机上操作…", 16f, Ui.TEAL_DEEP, bold = true)
                        "DONE" -> label("已完成" + if (note.isNotBlank()) "：$note" else "", 16f, Ui.TEAL_DEEP, bold = true)
                        "FAILED" -> label("未能完成" + if (note.isNotBlank()) "：$note" else "", 16f, Ui.RED_DEEP, bold = true)
                        "STOPPED" -> label("老人已停止操作" + if (note.isNotBlank()) "：$note" else "", 16f, Ui.AMBER, bold = true)
                        else -> label(st, 15f, Ui.MUTED, bold = false)
                    }
                }
            }
        }
        button("刷新老人需求", true) { loadList() }
        if (!loading) {
            // 有进行中的任务时自动轮询状态（老人端老人停止或完成后会更新）。
            val l = items
            if (l != null) {
                for (i in 0 until l.length()) {
                    val st = l.optJSONObject(i)?.optString("state")
                    if (st == "STARTED" || st == "RUNNING") {
                        handler.postDelayed(screenPoll, 2500)
                        break
                    }
                }
            }
        }
    }

    private fun sendRequest() {
        if (loading) return
        val text = input?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            Toast.makeText(this, "请先写下需要家人帮什么", Toast.LENGTH_SHORT).show()
            return
        }
        loading = true
        message = ""
        sentNote = ""
        render()
        thread {
            var ok = false
            var failure = ""
            try {
                AssistRemote.requestHelp(cfg, text)
                ok = true
            } catch (e: HttpOpException) {
                failure = when (e.code) {
                    401, 403 -> "请检查老人端身份和 Token。"
                    404 -> "当前家庭后端没有协助接口，请连接新版家庭后端。"
                    else -> "发送失败（${e.code}），请稍后再试。"
                }
            } catch (_: Exception) {
                failure = "连接失败，请检查家庭后端。"
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                loading = false
                if (ok) {
                    input?.setText("")
                    sentNote = "已把需求发给家人。家人可以直接让小安帮忙操作手机。"
                } else {
                    message = failure
                }
                render()
            }
        }
    }

    private fun loadList() {
        if (elder || loading) return
        loading = true
        message = ""
        if (active && ::column.isInitialized) render()
        thread {
            var failure = ""
            var fetched: JSONArray? = null
            try {
                fetched = AssistRemote.listScreenRequests(cfg)
            } catch (e: HttpOpException) {
                failure = when (e.code) {
                    401, 403 -> "请检查家人端身份和 Token。"
                    404 -> "当前家庭后端还没有协助接口。"
                    else -> "读取老人需求失败（${e.code}）。"
                }
            } catch (_: Exception) {
                failure = "连接失败，请检查家庭后端。"
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                loading = false
                if (fetched != null) {
                    items = fetched
                    message = ""
                } else if (failure.isNotEmpty()) {
                    message = failure
                }
                if (active) render()
            }
        }
    }

    private fun pollScreenStatus(requestId: String) {
        if (loading) return
        thread {
            val updated = try {
                AssistRemote.screenStatus(cfg, requestId)
            } catch (_: Exception) {
                null
            }
            if (updated == null) return@thread
            runOnUiThread {
                if (isDestroyed || isFinishing || !active) return@runOnUiThread
                val list = items
                if (list != null) {
                    for (i in 0 until list.length()) {
                        val it = list.optJSONObject(i) ?: continue
                        if (it.optString("requestId") == requestId) {
                            it.put("state", updated.optString("state", it.optString("state")))
                            it.put("note", updated.optString("note", ""))
                        }
                    }
                }
                if (!loading) render()
            }
        }
    }

    private fun startScreenControl(requestId: String) {
        if (elder || loading) return
        loading = true
        message = ""
        sentNote = ""
        render()
        thread {
            var ok = false
            var failure = ""
            try {
                AssistRemote.startScreenRequest(cfg, requestId)
                ok = true
            } catch (e: HttpOpException) {
                failure = when (e.code) {
                    410 -> "这条需求已过期或不存在，请让老人重新发一次。"
                    409 -> "这条需求已经处理过了。"
                    else -> "启动失败（${e.code}），请稍后再试。"
                }
            } catch (_: Exception) {
                failure = "连接失败，请检查家庭后端。"
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                loading = false
                if (ok) {
                    sentNote = "已启动：小安正在老人的手机上操作，请稍候…"
                } else {
                    message = failure
                }
                render()
                if (ok && active) loadList()
            }
        }
    }
}
