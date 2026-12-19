package com.xiaoan.v2

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** 模型规划的一步屏幕操作（白名单动作）。 */
data class ScreenAction(
    val action: String,
    val id: Int? = null,
    val text: String = "",
    val setting: String = "",
    val say: String = ""
)

/** 屏幕操作安全策略（纯逻辑，可单测）：动作白名单、敏感目标/页面拦截。 */
object ScreenPolicy {
    val ACTIONS = setOf(
        "TAP", "SET_TEXT", "OPEN_SETTINGS", "BACK", "HOME",
        "SWIPE_UP", "SWIPE_DOWN", "WAIT", "DONE", "FAIL", "UNSUPPORTED"
    )
    val SETTINGS = setOf("WIFI", "BLUETOOTH", "SOUND", "DISPLAY", "BATTERY", "DATE")
    val SETTING_LABELS = mapOf(
        "WIFI" to "无线网络设置", "BLUETOOTH" to "蓝牙设置", "SOUND" to "声音设置",
        "DISPLAY" to "显示设置", "BATTERY" to "省电设置", "DATE" to "日期和时间设置"
    )

    // 非付款类敏感需求：密码、验证码、删除、卸载、安装等，在开始前就拒绝。
    // 金钱/银行/付款类需求不在这里提前拒绝：小安可以先帮老人打开页面、查找或填写信息，到付款页面再停手交给老人。
    private val SENSITIVE_GOAL = listOf(
        "密码", "验证码", "删除", "卸载", "安装", "恢复出厂", "注销", "授权", "身份证"
    )
    // 真正的付款/收银台/确认订单/转账等页面：到达这里才停止并由老人本人接手操作。
    // 注意不要把“支付宝、微信支付、钱包、银行、余额、账单”等应用首页常见词放进来，否则会在最开始就误停。
    private val PAYMENT_SCREEN = listOf(
        "收银台", "确认订单", "提交订单", "订单金额", "实付款", "待支付", "支付方式",
        "确认付款", "立即付款", "去付款", "确认支付", "立即支付", "去支付", "支付密码", "请输入支付密码", "免密支付",
        "付款码", "向商家付款", "扫码付款", "转账金额", "确认转账", "收款人", "银行卡号", "添加银行卡", "绑定银行卡",
        "确认提现", "提现到账", "确认充值", "充值金额", "确认还款", "立即还款", "还款金额", "分期付款", "确认购买"
    )
    // 其它敏感页面：涉及删除/安装/恢复出厂等，也直接停止。
    private val OTHER_SENSITIVE_SCREEN = listOf(
        "输入密码", "请输入验证码", "输入验证码", "获取验证码", "恢复出厂设置", "删除数据",
        "卸载应用", "安装应用", "安装未知应用", "授权管理"
    )
    // 最终付款/确认类按钮：即使在非典型付款页面上出现，也不允许小安代点。
    private val SENSITIVE_TARGET = listOf(
        "确认支付", "立即支付", "去支付", "确认付款", "立即付款", "去付款", "确认购买", "提交订单", "确认订单",
        "确认转账", "立即转账", "确认提现", "立即提现", "确认充值", "立即充值", "确认还款", "立即还款",
        "付款码", "向商家付款", "免密支付", "添加银行卡", "绑定银行卡",
        "删除", "卸载", "安装", "授权", "注销", "恢复出厂"
    )
    // 小安绝不代填的机密信息；金额、收款人、搜索词等普通文字可在到达付款页前填写。
    private val SENSITIVE_INPUT = listOf(
        "密码", "验证码", "支付密码", "银行卡号", "卡号", "身份证号", "CVV"
    )

    private val OPERATE_VERBS = listOf(
        "打开", "关闭", "开启", "关掉", "调大", "调小", "调高", "调低", "设置",
        "切换到", "切换成", "连接", "连一下", "帮我开", "帮我关", "帮我调", "调到"
    )
    private val OPERATE_TARGETS = listOf(
        "无线", "wifi", "wi-fi", "蓝牙", "声音", "音量", "亮度", "字体", "显示",
        "省电", "电池", "日期", "时间", "飞行模式", "热点", "手电筒", "设置"
    )

    fun isSensitiveGoal(goal: String): Boolean = SENSITIVE_GOAL.any { goal.contains(it) }

    /** 当前屏幕是否为付款/金钱/银行类页面（须停止并由用户本人接手）。 */
    fun isPaymentScreen(screenText: String): Boolean = PAYMENT_SCREEN.any { screenText.contains(it) }

    /** 其它需要立即停止的敏感页面（删除、安装应用、恢复出厂等）。 */
    fun isSensitiveScreen(screenText: String): Boolean =
        isPaymentScreen(screenText) || OTHER_SENSITIVE_SCREEN.any { screenText.contains(it) }

    fun isSensitiveTarget(label: String): Boolean = SENSITIVE_TARGET.any { label.contains(it) }

    /** 模型未明确给出 operate 字段时的本地兜底判断（只用于明显的“帮我操作”请求）。 */
    fun looksOperable(question: String): Boolean {
        val q = question.replace(Regex("\\s+"), "")
        if (q.isEmpty() || isSensitiveGoal(q)) return false
        if (listOf("怎么", "如何", "为什么", "是什么", "什么意思", "步骤", "教程").any { q.contains(it) }) return false
        return OPERATE_VERBS.any { q.contains(it) } && OPERATE_TARGETS.any { q.contains(it, ignoreCase = true) }
    }

    /** 解析模型返回的一步动作；不是合法 JSON 或动作不在白名单时返回 null。 */
    fun parseAction(raw: String): ScreenAction? {
        val obj = QuestionSafety.extractJsonObject(raw) ?: return null
        val action = obj.optString("action", "").trim().uppercase()
        if (action !in ACTIONS) return null
        val id = when {
            obj.has("id") && !obj.isNull("id") -> obj.optString("id", "").trim().toIntOrNull()
            else -> null
        }
        return ScreenAction(
            action = action,
            id = id,
            text = obj.optString("text", "").trim().take(120),
            setting = obj.optString("setting", "").trim().uppercase(),
            say = obj.optString("say", "").trim().take(80)
        )
    }

    /** 在执行一步动作前做安全校验；返回 null 表示允许，否则返回给老人看的原因。 */
    fun validate(action: ScreenAction, snapshot: UiSnapshot): String? {
        if (action.action !in ACTIONS) return "小安不能执行这种操作，已停止。"
        return when (action.action) {
            "TAP" -> {
                val id = action.id ?: return "小安没有选对屏幕上的按钮，已停止。"
                val el = snapshot.elements.firstOrNull { it.id == id }
                    ?: return "屏幕已经变化，小安找不到刚才的按钮，已停止。"
                if (el.password) return "这是密码输入框，小安不能操作，已停止。"
                val label = el.text + " " + el.desc
                if (isSensitiveTarget(label)) return "这一步是付款确认或敏感操作，小安不能代点，请你本人接手操作。"
                null
            }
            "SET_TEXT" -> {
                val id = action.id ?: return "小安没有选对输入框，已停止。"
                val el = snapshot.elements.firstOrNull { it.id == id }
                    ?: return "屏幕已经变化，小安找不到输入框，已停止。"
                if (!el.editable || el.password) return "这里不能由小安输入文字，已停止。"
                if (action.text.isBlank()) return "没有要输入的文字，已停止。"
                if (SENSITIVE_INPUT.any { action.text.contains(it) }) return "小安不能代填密码、验证码或支付信息，已停止。"
                null
            }
            "OPEN_SETTINGS" -> if (action.setting in SETTINGS) null else "小安不能打开这个设置页，已停止。"
            "BACK", "HOME", "SWIPE_UP", "SWIPE_DOWN", "WAIT" -> null
            "DONE", "FAIL", "UNSUPPORTED" -> null
            else -> "小安不能执行这种操作，已停止。"
        }
    }

    fun describe(action: ScreenAction): String = when (action.action) {
        "TAP" -> "正在点按屏幕上的按钮"
        "SET_TEXT" -> "正在输入文字"
        "OPEN_SETTINGS" -> "正在打开" + (SETTING_LABELS[action.setting] ?: "设置页")
        "BACK" -> "正在返回上一页"
        "HOME" -> "正在回到主屏幕"
        "SWIPE_UP" -> "正在向上滑动"
        "SWIPE_DOWN" -> "正在向下滑动"
        "WAIT" -> "正在等待页面加载"
        else -> "正在处理"
    }
}

/** 屏幕操作运行态（同一时刻只允许一个 Agent；用户可通过悬浮条/页面按钮请求停止）。 */
object ScreenControl {
    private val busy = AtomicBoolean(false)

    @Volatile
    var stopRequested: Boolean = false
        private set

    val active: Boolean get() = busy.get()

    fun tryBegin(): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        stopRequested = false
        return true
    }

    fun end() {
        stopRequested = false
        busy.set(false)
    }

    fun requestStop() {
        if (busy.get()) stopRequested = true
    }

    fun updateProgress(text: String) {
        XiaoanScreenService.updateControlOverlay(text)
    }
}

data class ScreenResult(val outcome: String, val message: String)

/**
 * 小安屏幕操作 Agent：读取当前屏幕 → 让模型选择下一步白名单动作 → 由无障碍服务执行 → 循环，
 * 最多 8 步；所有涉及支付/密码/验证码/删除/安装等敏感操作都会在执行前被拦截。
 * outcome: DONE / FAILED / STOPPED / NEED_ACCESSIBILITY / BUSY
 */
object ScreenAgent {
    const val MAX_STEPS = 8
    private const val STEP_WAIT_MS = 900L

    fun run(config: AppConfig, goal: String, onProgress: ((String) -> Unit)? = null): ScreenResult {
        if (!ScreenControl.tryBegin()) return ScreenResult("BUSY", "小安正在执行另一项操作，请稍候。")
        try {
            val g = goal.trim()
            if (g.isEmpty()) return ScreenResult("FAILED", "没有听清要小安做什么。")
            if (ScreenPolicy.isSensitiveGoal(g)) {
                return ScreenResult("FAILED", "这件事涉及密码、验证码、删除或安装等敏感操作，小安不能代办，请你自己操作或让家人陪着处理。")
            }
            if (!XiaoanScreenService.isConnected()) {
                return ScreenResult("NEED_ACCESSIBILITY", "要操作手机，请先在手机“设置 → 无障碍”里开启“小安屏幕操作”。")
            }
            XiaoanScreenService.showControlOverlay("小安正在操作：准备中")
            val history = JSONArray()
            var outcome = ""
            var message = ""
            for (step in 1..MAX_STEPS) {
                if (ScreenControl.stopRequested) {
                    outcome = "STOPPED"
                    message = "已停止操作"
                    break
                }
                val snap = XiaoanScreenService.snapshot()
                if (snap == null || snap.elements.isEmpty()) {
                    XiaoanScreenService.home()
                    Thread.sleep(700)
                    continue
                }
                if (ScreenPolicy.isPaymentScreen(snap.screenText)) {
                    // 付款/金钱/银行页面：绝不继续点，立即停手并交给用户本人操作。
                    outcome = "HANDOVER"
                    message = "当前页面涉及付款或金钱操作，小安已停止，请你本人接手操作。"
                    ScreenControl.updateProgress("涉及付款页面，小安已停止，请你本人接手操作")
                    try { Thread.sleep(2200) } catch (_: InterruptedException) {}
                    break
                }
                if (ScreenPolicy.isSensitiveScreen(snap.screenText)) {
                    outcome = "FAILED"
                    message = "当前页面涉及删除、安装或授权等敏感操作，小安已停止。"
                    break
                }
                val raw = try {
                    Gpt.planScreen(config, g, step, snap.toJson(), history)
                } catch (_: Exception) {
                    outcome = "FAILED"
                    message = "模型暂时不可用，小安已停止操作。"
                    break
                }
                if (ScreenControl.stopRequested) {
                    outcome = "STOPPED"
                    message = "已停止操作"
                    break
                }
                val action = ScreenPolicy.parseAction(raw)
                if (action == null) {
                    outcome = "FAILED"
                    message = "小安没能判断下一步操作，已停止。"
                    break
                }
                if (action.action == "DONE") {
                    outcome = "DONE"
                    message = action.say.ifBlank { "操作完成" }
                    break
                }
                if (action.action == "FAIL" || action.action == "UNSUPPORTED") {
                    outcome = "FAILED"
                    message = action.say.ifBlank { "小安无法完成这项操作。" }
                    break
                }
                val invalid = ScreenPolicy.validate(action, snap)
                if (invalid != null) {
                    outcome = "FAILED"
                    message = invalid
                    break
                }
                val say = action.say.ifBlank { ScreenPolicy.describe(action) }
                ScreenControl.updateProgress(say)
                onProgress?.invoke(say)
                history.put(JSONObject().put("action", action.action).put("say", say))
                val ok = when (action.action) {
                    "TAP" -> XiaoanScreenService.tap(action.id ?: -1)
                    "SET_TEXT" -> XiaoanScreenService.setText(action.id ?: -1, action.text)
                    "OPEN_SETTINGS" -> XiaoanScreenService.openSettings(action.setting)
                    "BACK" -> XiaoanScreenService.back()
                    "HOME" -> XiaoanScreenService.home()
                    "SWIPE_UP" -> XiaoanScreenService.swipe(up = true)
                    "SWIPE_DOWN" -> XiaoanScreenService.swipe(up = false)
                    "WAIT" -> true
                    else -> false
                }
                if (!ok) {
                    outcome = "FAILED"
                    message = "刚才的操作没有成功：$say"
                    break
                }
                Thread.sleep(STEP_WAIT_MS)
            }
            if (outcome.isEmpty()) {
                outcome = "FAILED"
                message = "操作步骤太多，小安先停在这里。"
            }
            return ScreenResult(outcome, message)
        } catch (_: InterruptedException) {
            return ScreenResult("STOPPED", "已停止操作")
        } catch (_: Exception) {
            return ScreenResult("FAILED", "小安操作屏幕时出了问题，已停止。")
        } finally {
            XiaoanScreenService.hideControlOverlay()
            ScreenControl.end()
        }
    }
}
