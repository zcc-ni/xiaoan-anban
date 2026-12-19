package com.xiaoan.v2

/**
 * LIVE.md 真实模式硬门槛（纯逻辑，可单测）：
 * 不提供样例/模拟开关；新装与升级均强制真实模式；缺少任何配置或麦克风权限必须明确提示且不得启动采集。
 */
object RealModeGate {
    const val SERVER = "服务端地址"
    const val ELDER_TOKEN = "老人端 Token"
    const val ENDPOINT = "模型接口地址"
    const val MODEL = "模型 ID"
    const val API_KEY = "模型 API Key"

    data class Missing(val config: List<String>, val mic: Boolean) {
        val any: Boolean get() = config.isNotEmpty() || mic
        val none: Boolean get() = !any
    }

    fun missing(cfg: AppConfig, micGranted: Boolean): Missing {
        val out = ArrayList<String>()
        try {
            Net.baseUrl(cfg)
        } catch (_: Exception) {
            out.add(SERVER)
        }
        if (cfg.elderToken.trim().isEmpty()) out.add(ELDER_TOKEN)
        val endpoint = cfg.gptEndpoint.trim()
        if (endpoint.isEmpty() || !(endpoint.startsWith("http://") || endpoint.startsWith("https://"))) {
            out.add(ENDPOINT)
        }
        if (cfg.gptModel.trim().isEmpty()) out.add(MODEL)
        if (cfg.gptApiKey.trim().isEmpty()) out.add(API_KEY)
        return Missing(out, !micGranted)
    }

    fun summary(m: Missing): String {
        if (m.none) return ""
        if (m.config.isEmpty() && m.mic) return "开始前还需允许麦克风权限，才能开始真实守护。"
        val list = m.config.joinToString("、")
        val missing = if (m.mic) "$list、麦克风权限" else list
        val help = if (m.config.all { it == SERVER || it == ELDER_TOKEN })
            "请在开发设置中连接家庭后端。单独问小安无需家庭连接。"
        else "请在开发设置中检查连接和模型信息。"
        return "开始前还需完成：$missing。$help"
    }
}

/** 把内部错误/结果状态转换为面向老人/家属的简短中文；不显示 eventId、reminderId、HTTP 等技术调试信息。 */
object HumanText {
    fun error(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        return when {
            s.startsWith("开始前还需") -> s
            s.startsWith("模型失败") && (s.contains("转写") || s.contains("无音频")) ->
                "模型识别失败，没有收到有效文字。请用「问小安」确认文字后发送。"
            s.startsWith("模型失败") && (s.contains("401") || s.contains("403")) ->
                "模型连接未获授权，请检查模型密钥和访问权限。"
            s.startsWith("模型失败") && s.contains("429") -> "模型服务繁忙或额度不足，请稍后再试。"
            s.startsWith("模型失败") && s.contains("timeout", true) -> "等待模型回复超时，请检查网络。"
            s.startsWith("模型失败") -> "模型识别失败，本次没有生成提醒，请稍后再试。"
            s.contains("上报失败") || s.contains("自动重试") -> "提醒发送失败，正在自动重试…"
            s.contains("麦克风权限") -> "需要允许麦克风权限，才能开始真实守护。"
            s.contains("前台服务启动失败") || s.contains("启动前台服务失败") || s.contains("启动失败") ->
                "守护服务启动失败，请稍后重试。"
            else -> "刚才的操作没有完成，请稍后再试。"
        }
    }

    fun outcomeLabel(outcome: String, urgent: Boolean): String = when (outcome) {
        "pending_window" -> "正在等待确认（3 秒）"
        "sending_open" -> "正在发送提醒…"
        "sent_created", "sent_duplicate" ->
            if (urgent) "已发送安全求助 · 家人会立即收到" else "已发送提醒 · 仅摘要给家人"
        "send_failed_retrying" -> "发送失败 · 正在自动重试"
        "stopped_while_sending" -> "已停止 · 发送未完成"
        "backend_ignored" -> "后端未创建提醒"
        "local_blocked" -> "已在本机拦截 · 未发送"
        "local_blocked_no_reminder" -> "已拦截 · 无需发送"
        "queued_after_create" -> "已记录撤销 · 等待发送结果"
        "processing_close" -> "正在处理关闭…"
        "sending_close" -> "正在发送关闭…"
        "sent_resolved" -> "已关闭提醒 · 家人端已同步"
        "sent_revoked" -> "已撤销提醒 · 家人端已同步"
        "no_target" -> "当前没有可关闭的提醒"
        "ambiguous_no_send" -> "存在多条提醒 · 未自动处理"
        "ignored" -> "未生成提醒"
        "model_failed" -> "模型识别失败 · 未发送"
        "stopped_before_send" -> "已停止 · 未发送"
        "stopped_before_close" -> "已停止 · 未完成撤销"
        else -> "已记录"
    }
}
