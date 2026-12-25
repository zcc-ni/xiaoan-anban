package com.xiaoan.v2

import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.net.ssl.SSLException

/** 问小安的模型回复：回答 + 现实危险 + 是否直接操作手机 + 是否请求家人协助 + 值得长期记住的事实（remember）。 */
data class QuestionVerdict(
    val answer: String,
    val dangerous: Boolean,
    val operate: Boolean = false,
    val assist: Boolean = false,
    val remember: String = ""
)

/**
 * 问小安的危险问题分析与子女端推送：
 * - 模型按提示返回 {"answer":"...","danger":true/false}，优先采用模型对问题的分析；
 * - 模型没有按 JSON 返回或调用失败时，用本地高置信危险信号兜底，避免漏报现实危险；
 * - 危险问题只向子女端推送既有事件摘要 ALERT（不含提问原文），复用 /api/v1/voice/reports。
 */
object QuestionSafety {
    const val SOURCE = "elder_question"
    private const val MAX_ANSWER_CHARS = 2400

    /** 本地兜底信号：只在模型未给出结构化 danger 判断时使用。 */
    private val STRONG_SIGNALS = listOf(
        "着火了", "着火", "起火了", "起火", "失火了", "失火", "冒烟", "浓烟",
        "煤气泄漏", "燃气泄漏", "煤气漏", "燃气漏", "漏气了", "漏气", "煤气味", "燃气味",
        "漏电", "触电", "电到", "被电",
        "摔倒了", "摔倒", "跌倒", "摔了一跤", "起不来", "爬不起来",
        "胸痛", "胸口疼", "胸口痛", "心绞痛", "心梗",
        "喘不上气", "喘不过气", "呼吸困难", "透不过气", "不能呼吸",
        "口齿不清", "说话不清", "嘴歪", "口眼歪斜", "半身不遂", "半边身子", "手脚无力", "突然没劲",
        "大出血", "流血不止", "止不住血", "吐血", "咳血",
        "昏迷", "晕倒", "不省人事", "叫不醒", "意识不清",
        "抽搐", "抽风", "噎住", "噎到了", "窒息", "卡喉",
        "中毒", "吃错药", "喝农药", "老鼠药", "安眠药",
        "溺水", "掉进水里",
        "自杀", "轻生", "不想活", "活不下去了", "寻死",
        "救命", "呼救", "有人受伤", "受伤了", "流血了", "烧伤了", "烫伤了",
        "被锁", "卡住了", "地震", "被撞", "出车祸", "车祸", "摔下", "坠楼"
    )
    private val HYPOTHETICAL = listOf(
        "如果", "假如", "要是", "万一", "假设", "比如", "例如",
        "听说", "新闻", "电影", "电视", "别人家", "邻居家"
    )

    fun looksDangerous(question: String): Boolean {
        val q = question.replace(Regex("\\s+"), "")
        if (q.isEmpty()) return false
        if (HYPOTHETICAL.any { q.contains(it) }) return false
        return STRONG_SIGNALS.any { q.contains(it) }
    }

    /** 解析模型回复：容忍 ```json 代码块与前后说明；不合格时退回原文回答 + 本地兜底。 */
    fun parseModelReply(raw: String, question: String): QuestionVerdict {
        val text = raw.trim()
        val obj = extractJsonObject(text)
        if (obj != null) {
            val answer = obj.optString("answer", "").trim()
            if (answer.isNotEmpty()) {
                val dangerous = when (val d = obj.opt("danger")) {
                    is Boolean -> d
                    is String -> d.trim().equals("true", ignoreCase = true)
                    is Number -> d.toInt() != 0
                    else -> looksDangerous(question)
                }
                // 危险问题优先：危险时不执行屏幕操作；模型没给 operate 时用本地兜底。
                val operate = !dangerous && when (val o = obj.opt("operate")) {
                    is Boolean -> o
                    is String -> o.trim().equals("true", ignoreCase = true)
                    is Number -> o.toInt() != 0
                    else -> ScreenPolicy.looksOperable(question)
                }
                // 家人协助：老人明确请求家人帮忙时由问小安自动向子女发送协助请求；危险时由 danger 处理，不重复发送。
                val assist = !dangerous && when (val a = obj.opt("assist")) {
                    is Boolean -> a
                    is String -> a.trim().equals("true", ignoreCase = true)
                    is Number -> a.toInt() != 0
                    else -> !operate && looksFamilyHelp(question)
                }
                val remember = obj.optString("remember", "").trim().take(120)
                return QuestionVerdict(answer.take(MAX_ANSWER_CHARS), dangerous, operate, assist, remember)
            }
            return QuestionVerdict("没有收到有效回答，请稍后再试。", looksDangerous(question), false, false)
        }
        val fallback = text.ifBlank { "没有收到有效回答，请稍后再试。" }
        val op = ScreenPolicy.looksOperable(question)
        return QuestionVerdict(fallback.take(MAX_ANSWER_CHARS), looksDangerous(question), op, !op && looksFamilyHelp(question))
    }

    private val FAMILY_WORDS = listOf("家人", "女儿", "儿子", "孩子", "闺女", "老伴", "亲戚", "小杰", "子女")
    private val HELP_WORDS = listOf(
        "帮我", "帮忙", "帮一帮", "来帮", "过来帮", "照顾", "陪我", "来处理", "来看我",
        "联系", "告诉", "叫", "找", "需要", "不方便", "搭把手"
    )

    /** 模型没给 assist 字段时的本地兜底：同时出现家人称呼 + 求助/联系动作才算。 */
    fun looksFamilyHelp(question: String): Boolean {
        val q = question.replace(Regex("\\s+"), "")
        if (q.isEmpty()) return false
        if (FAMILY_WORDS.none { q.contains(it) }) return false
        if (HELP_WORDS.none { q.contains(it) }) return false
        // 排除“女儿的电话是多少”“儿子生日是哪天”等纯信息询问
        val infoOnly = listOf("是多少", "是哪天", "叫什么", "生日", "电话是多少", "住在哪")
        if (infoOnly.any { q.contains(it) }) return false
        return true
    }

    /** 从文本中取出第一个完整的 JSON 对象（处理字符串内的括号与转义）。 */
    fun extractJsonObject(text: String): JSONObject? {
        var start = text.indexOf('{')
        while (start >= 0) {
            var depth = 0
            var inString = false
            var escaped = false
            var end = -1
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == '"') inString = false
                } else when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            end = i
                            break
                        }
                    }
                }
            }
            if (end > start) {
                try {
                    return JSONObject(text.substring(start, end + 1))
                } catch (_: Exception) {
                    // 继续尝试后面的对象
                }
            }
            start = text.indexOf('{', start + 1)
        }
        return null
    }

    /** 把问小安模型调用的异常转成老人能看懂的中文提示（不暴露技术细节）。 */
    fun friendlyModelError(e: Exception?): String = when (e) {
        is IllegalArgumentException -> "请在开发设置中检查模型地址、模型名称和密钥。"
        is SocketTimeoutException -> "等待模型超时，请检查网络。"
        is UnknownHostException -> "手机无法找到模型服务器，请检查网络。"
        is SSLException -> "安全连接失败，请检查手机时间和网络。"
        is IOException -> {
            val status = Regex("HTTP ([0-9]{3})").find(e.message.orEmpty())?.groupValues?.get(1)
            when (status) {
                "401", "403" -> "模型授权失败，请检查密钥和模型权限。"
                "429" -> "模型服务繁忙或额度不足。"
                "404" -> "找不到模型或接口地址。"
                null -> "未收到有效回复，请检查网络或稍后再试。"
                else -> "模型请求失败（$status），请稍后再试。"
            }
        }
        else -> "本次提问未完成。"
    }

    /** 事件摘要 + 紧急字段：不携带提问原文。 */
    fun buildAlertRequest(eventId: String, question: String = ""): VoiceReportRequest = VoiceReportRequest(
        eventId = eventId,
        sessionId = eventId,
        needReminder = true,
        topic = "URGENT",
        intent = "ALERT",
        priority = "URGENT",
        summary = EventSummary.urgent(question),
        source = SOURCE
    )

    /** 家庭后端与老人端 Token 都已配置时才可推送。 */
    fun canPush(config: AppConfig): Boolean = try {
        Net.baseUrl(config)
        config.elderToken.trim().isNotEmpty()
    } catch (_: Exception) {
        false
    }

    /**
     * 推送危险提醒到子女端（只发事件摘要，不发提问原文）。
     * 网络错误或服务端 5xx 时用同一 eventId 重试（后端按 eventId 幂等）；4xx 不重试。
     */
    fun pushDanger(config: AppConfig, maxAttempts: Int = 3, backoffMs: Long = 1200L, question: String = ""): Boolean {
        if (!canPush(config)) return false
        val eventId = UUID.randomUUID().toString()
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        val request = buildAlertRequest(eventId, question)
        val segment = ReportSegment(now, 0L, 0L)
        val attempts = maxAttempts.coerceAtLeast(1)
        for (attempt in 0 until attempts) {
            try {
                val result = Net.postVoiceReport(config, request, segment)
                return result.result == "CREATED" || result.result == "DUPLICATE"
            } catch (e: HttpOpException) {
                if (e.code in 400..499) return false
            } catch (_: IOException) {
                // 网络抖动：同一 eventId 再试；后端按 eventId 幂等。
            } catch (_: Exception) {
                return false
            }
            if (attempt < attempts - 1) {
                try {
                    Thread.sleep(backoffMs * (attempt + 1))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        }
        return false
    }
}
