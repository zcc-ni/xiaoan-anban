package com.xiaoan.v2

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 当前屏幕上的一个可见元素（由无障碍服务快照得到，供模型按编号选择）。 */
data class UiElement(
    val id: Int,
    val text: String,
    val desc: String,
    val cls: String,
    val clickable: Boolean,
    val editable: Boolean,
    val password: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val viewId: String = ""
)

data class UiSnapshot(val elements: List<UiElement>, val screenText: String, val packageName: String) {
    fun toJson(): JSONArray {
        val arr = JSONArray()
        for (e in elements) {
            val o = JSONObject()
                .put("id", e.id)
                .put("class", e.cls)
            if (e.text.isNotEmpty()) o.put("text", e.text)
            if (e.desc.isNotEmpty()) o.put("desc", e.desc)
            if (e.clickable) o.put("clickable", true)
            if (e.editable) o.put("editable", true)
            if (e.scrollable) o.put("scrollable", true)
            if (e.checkable) {
                o.put("checkable", true)
                o.put("checked", e.checked)
            }
            if (e.viewId.isNotEmpty()) o.put("viewId", e.viewId)
            if (e.password) o.put("password", true)
            arr.put(o)
        }
        return arr
    }
}

/**
 * 小安屏幕操作的无障碍服务：
 * - 读取当前活动窗口的可见文字/按钮（绝不读取密码框内容）；
 * - 只执行 ScreenPolicy 允许的动作：点击、输入文字、返回、主页、上下滑、打开白名单系统设置；
 * - 操作期间在屏幕顶部显示常驻“停止”条；服务断开或用户点停止时，Agent 立即停止。
 */
class XiaoanScreenService : AccessibilityService() {
    companion object {
        @Volatile
        private var instance: XiaoanScreenService? = null

        fun isConnected(): Boolean = instance != null

        /** 在后台线程调用：取当前活动窗口快照（阻塞到主线程完成）。 */
        fun snapshot(): UiSnapshot? {
            val svc = instance ?: return null
            val ref = AtomicReference<UiSnapshot?>(null)
            val latch = CountDownLatch(1)
            svc.mainHandler.post {
                try {
                    ref.set(svc.captureSnapshot())
                } catch (_: Exception) {
                    ref.set(null)
                } finally {
                    latch.countDown()
                }
            }
            if (!latch.await(1800, TimeUnit.MILLISECONDS)) return null
            return ref.get()
        }

        fun tap(id: Int): Boolean = onMain { instance?.tapNode(id) ?: false } ?: false
        fun setText(id: Int, text: String): Boolean = onMain { instance?.setNodeText(id, text) ?: false } ?: false
        fun back(): Boolean = onMain { instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false } ?: false
        fun home(): Boolean = onMain { instance?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false } ?: false
        fun swipe(up: Boolean): Boolean = onMain { instance?.swipeScreen(up) ?: false } ?: false

        fun openSettings(kind: String): Boolean {
            val action = when (kind.uppercase()) {
                "WIFI" -> Settings.ACTION_WIFI_SETTINGS
                "BLUETOOTH" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "SOUND" -> Settings.ACTION_SOUND_SETTINGS
                "DISPLAY" -> Settings.ACTION_DISPLAY_SETTINGS
                "BATTERY" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                "DATE" -> Settings.ACTION_DATE_SETTINGS
                else -> return false
            }
            return onMain {
                val svc = instance ?: return@onMain false
                try {
                    svc.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                } catch (_: Exception) {
                    false
                }
            } ?: false
        }

        fun showControlOverlay(text: String) {
            onMain { instance?.showOverlay(text) }
        }

        fun updateControlOverlay(text: String) {
            onMain { instance?.updateOverlay(text) }
        }

        fun hideControlOverlay() {
            onMain { instance?.hideOverlay() }
        }

        private fun <T> onMain(block: () -> T): T? {
            val svc = instance ?: return null
            if (Looper.myLooper() == Looper.getMainLooper()) return block()
            val ref = AtomicReference<T?>()
            val latch = CountDownLatch(1)
            svc.mainHandler.post {
                try {
                    ref.set(block())
                } catch (_: Exception) {
                    ref.set(null)
                } finally {
                    latch.countDown()
                }
            }
            latch.await(2000, TimeUnit.MILLISECONDS)
            return ref.get()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val nodeMap = HashMap<Int, AccessibilityNodeInfo>()
    private var overlayView: LinearLayout? = null
    private var overlayText: TextView? = null
    private var overlayParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        try {
            val info = serviceInfo
            if (info != null) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                serviceInfo = info
            }
        } catch (_: Exception) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        if (instance === this) instance = null
        ScreenControl.requestStop()
        hideOverlay()
    }

    // ---------- 屏幕快照 ----------

    private fun captureSnapshot(): UiSnapshot? {
        val root = rootInActiveWindow ?: return null
        val all = ArrayList<AccessibilityNodeInfo>()
        val textBuf = StringBuilder()
        val pkg = root.packageName?.toString().orEmpty()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 26 || all.size > 500) return
            try {
                if (!node.isVisibleToUser) return
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val password = node.isPassword
                val clsRaw = node.className?.toString().orEmpty()
                val switchLike = clsRaw.endsWith("Switch") || clsRaw.endsWith("CheckBox") ||
                    clsRaw.endsWith("ToggleButton") || clsRaw.endsWith("RadioButton") ||
                    clsRaw.endsWith("Button") || clsRaw.endsWith("ImageButton")
                val interactive = node.isClickable || node.isEditable || node.isScrollable ||
                    node.isCheckable || switchLike
                if (!password && (text.isNotEmpty() || desc.isNotEmpty())) {
                    if (textBuf.length < 3000) textBuf.append(text.ifEmpty { desc }).append(' ')
                }
                if (interactive || text.isNotEmpty() || desc.isNotEmpty()) all.add(node)
                val n = node.childCount
                for (i in 0 until n) walk(node.getChild(i), depth + 1)
            } catch (_: Exception) {
            }
        }
        walk(root, 0)

        val interactive = all.filter {
            it.isClickable || it.isEditable || it.isScrollable || it.isCheckable ||
                (it.className?.toString().orEmpty().let { c -> c.endsWith("Switch") || c.endsWith("CheckBox") || c.endsWith("Button") || c.endsWith("ImageButton") })
        }
        val labels = all.filter { n -> n !in interactive }
        val selected = ArrayList<AccessibilityNodeInfo>()
        for (n in interactive) if (selected.size < 30) selected.add(n)
        for (n in labels) if (selected.size < 48) selected.add(n)
        val limit = selected

        nodeMap.clear()
        val elements = ArrayList<UiElement>(limit.size)
        var id = 0
        for (n in limit) {
            try {
                id += 1
                nodeMap[id] = n
                val password = n.isPassword
                val rawText = if (password) "" else (n.text?.toString()?.trim().orEmpty().take(80))
                val hint = if (password) "" else (try { n.hintText?.toString()?.trim().orEmpty().take(80) } catch (_: Exception) { "" })
                val rawDesc = if (password) "密码输入框" else {
                    val d = n.contentDescription?.toString()?.trim().orEmpty()
                    if (d.isNotEmpty()) d.take(80) else hint
                }
                val viewId = try {
                    n.viewIdResourceName?.substringAfterLast('/')?.take(48).orEmpty()
                } catch (_: Exception) {
                    ""
                }
                elements.add(
                    UiElement(
                        id = id,
                        text = rawText,
                        desc = rawDesc,
                        cls = (n.className?.toString().orEmpty().substringAfterLast('.')),
                        clickable = n.isClickable,
                        editable = n.isEditable,
                        password = password,
                        scrollable = n.isScrollable,
                        checkable = n.isCheckable,
                        checked = n.isChecked,
                        viewId = viewId
                    )
                )
            } catch (_: Exception) {
            }
        }
        return UiSnapshot(elements, textBuf.toString(), pkg)
    }

    private fun tapNode(id: Int): Boolean {
        val node = nodeMap[id] ?: return false
        try {
            if (node.isClickable && node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        } catch (_: Exception) {
        }
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) return false
        return tapAt(rect.centerX().toFloat(), rect.centerY().toFloat())
    }

    private fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun setNodeText(id: Int, text: String): Boolean {
        val node = nodeMap[id] ?: return false
        if (!node.isEditable || node.isPassword) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                true
            } else {
                // 有些输入框需要先点一下获得焦点才能写入
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun swipeScreen(up: Boolean): Boolean {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val fromY = if (up) dm.heightPixels * 0.72f else dm.heightPixels * 0.30f
        val toY = if (up) dm.heightPixels * 0.30f else dm.heightPixels * 0.72f
        val path = Path().apply {
            moveTo(x, fromY)
            lineTo(x, toY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    // ---------- 顶部“停止”悬浮条（仅操作期间显示） ----------

    private fun showOverlay(text: String) {
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            if (overlayView == null) {
                val density = resources.displayMetrics.density
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((14 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
                    background = GradientDrawable().apply {
                        cornerRadius = 18 * density
                        setColor(Color.argb(238, 20, 52, 46))
                    }
                }
                val label = TextView(this).apply {
                    this.text = text
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    maxWidth = (230 * density).toInt()
                    maxLines = 2
                }
                val stop = TextView(this).apply {
                    this.text = "停止"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    paint.isFakeBoldText = true
                    gravity = Gravity.CENTER
                    setPadding((14 * density).toInt(), (6 * density).toInt(), (14 * density).toInt(), (6 * density).toInt())
                    background = GradientDrawable().apply {
                        cornerRadius = 14 * density
                        setColor(Color.rgb(180, 35, 24))
                    }
                    setOnClickListener {
                        ScreenControl.requestStop()
                        label.text = "正在停止…"
                    }
                }
                row.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                row.addView(stop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = (8 * density).toInt()
                })
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (6 * density).toInt()
                }
                overlayView = row
                overlayText = label
                overlayParams = params
                wm.addView(row, params)
            } else {
                overlayText?.text = text
            }
        } catch (_: Exception) {
            // 悬浮条失败不影响操作，仍有应用内状态与“停止”入口。
        }
    }

    private fun updateOverlay(text: String) {
        try {
            overlayView?.let { showOverlay(text) }
        } catch (_: Exception) {
        }
    }

    private fun hideOverlay() {
        try {
            val view = overlayView ?: return
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            wm.removeView(view)
        } catch (_: Exception) {
        } finally {
            overlayView = null
            overlayText = null
            overlayParams = null
        }
    }
}
