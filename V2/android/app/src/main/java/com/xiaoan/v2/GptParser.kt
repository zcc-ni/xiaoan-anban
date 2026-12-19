package com.xiaoan.v2

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * 纯 JVM 的模型 JSON 解析器（可单测）。
 * - 不读取/保存模型 summary 文本；只取 transcript 与结构化原始字段；
 * - 非法 JSON、缺少 transcript、空转写均抛出 IOException，由上层显示为“模型失败”，不静默当作 IGNORE；
 * - A20/3：明确无输入/不可转写的占位结果（无音频元数据、全部显式转写时长为零、整段仅为占位文本）
 *   必须作为“识别失败”抛出，不能作为原文、正常闲聊或有效语义；不靠单个词命中判定，结合返回结构区分。
 */
object GptParser {
    data class Result(val lines: List<TranscriptLine>, val raw: RawAnalysis)

    private val STOCK_NO_AUDIO_PREFIX = listOf(
        "未收到", "未提供", "没有收到", "没有提供", "未检测到", "未识别到", "没有检测到", "没有识别到", "未发现", "没有发现", "无有效"
    )
    private val STOCK_DETECT_PREFIX = listOf("未检测到", "未识别到", "没有检测到", "没有识别到")
    private val STOCK_AUDIO_WORD = listOf("音频", "语音", "声音", "输入", "audio", "speech", "voice")
    private val STOCK_BARE_FAILURE = setOf(
        "无法转写", "无法识别", "无法转录", "不能转写", "不能识别", "未能转写", "未能识别", "无法处理", "不能处理"
    )
    private val STOCK_ENGLISH_NO_AUDIO = Regex(
        "(?i)^(no|not any|no valid)\\s+(audio|speech|voice)(\\s+(was|is)?\\s*(received|provided|detected|found|available))?[.!]?$"
    )
    private val STOCK_ENGLISH_UNABLE = Regex(
        "(?i)^(unable|cannot|can't|could not|failed)\\s+to\\s+(transcribe|recognize|recognise|process)[^.!]*[.!]?$"
    )
    private val STOCK_NO_INPUT_ONLY = Regex(
        "^(未收到|未提供|没有收到|没有提供|未检测到|未识别到|没有检测到|没有识别到|未发现|没有发现|无有效)(任何|有效|到)?(音频|语音|声音|输入)(数据|内容|信号|信息)?$"
    )

    fun parse(content: String, segStartMs: Long, segEndMs: Long): Result {
        val s = content.trim()
        val a = s.indexOf('{')
        val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) throw IOException("模型响应不是有效 JSON")
        val obj = try {
            JSONObject(s.substring(a, b + 1))
        } catch (_: Exception) {
            throw IOException("模型响应 JSON 解析失败")
        }

        data class RawLine(val text: String, val start: Long?, val end: Long?)

        val rawLines = ArrayList<RawLine>()
        when (val tr = obj.opt("transcript")) {
            is JSONArray -> {
                for (i in 0 until tr.length()) {
                    when (val e = tr.opt(i)) {
                        is JSONObject -> {
                            val text = e.optString("text", "").trim()
                            if (text.isNotEmpty()) {
                                val s0 = if (e.has("startMs")) e.optLong("startMs", -1L) else -1L
                                val e0 = if (e.has("endMs")) e.optLong("endMs", -1L) else -1L
                                rawLines.add(RawLine(text, if (s0 >= 0) s0 else null, if (e0 >= 0) e0 else null))
                            }
                        }
                        is String -> if (e.trim().isNotEmpty()) rawLines.add(RawLine(e.trim(), null, null))
                    }
                }
            }
            is String -> if (tr.trim().isNotEmpty()) rawLines.add(RawLine(tr.trim(), null, null))
        }
        if (rawLines.isEmpty()) throw IOException("模型响应缺少转写")

        // A20/3：结合返回结构与整段文本识别“无输入/不可转写”占位；不把占位文本当有效转写。
        if (metadataSaysNoAudio(obj)) throw IOException("模型响应标记为无音频输入")
        val explicitlyTimed = rawLines.filter { it.start != null && it.end != null }
        if (explicitlyTimed.size == rawLines.size && explicitlyTimed.none { it.end!! > it.start!! }) {
            throw IOException("模型响应未包含可识别语音（转写时长为零）")
        }
        if (rawLines.all { isNoAudioPlaceholder(it.text) }) {
            throw IOException("模型响应为无音频或不可转写占位文本")
        }

        val span = (segEndMs - segStartMs).coerceAtLeast(1L)
        val totalChars = rawLines.sumOf { it.text.length }.coerceAtLeast(1)
        val lines = ArrayList<TranscriptLine>(rawLines.size)
        var cursor = segStartMs
        var charsSoFar = 0
        for (i in rawLines.indices) {
            val rl = rawLines[i]
            val start: Long
            val end: Long
            if (rl.start != null || rl.end != null) {
                start = (segStartMs + (rl.start ?: 0L)).coerceIn(segStartMs, segEndMs)
                val proposedEnd = if (rl.end != null) segStartMs + rl.end else {
                    val proportional = segStartMs + (span * (charsSoFar + rl.text.length) / totalChars)
                    max(start + 1L, proportional)
                }
                end = proposedEnd.coerceIn(start, segEndMs)
            } else {
                val remainingSpan = (segEndMs - cursor).coerceAtLeast(1L)
                val remainingChars = (totalChars - charsSoFar).coerceAtLeast(1)
                val dur = max(1L, (remainingSpan.toDouble() * rl.text.length / remainingChars).roundToLong())
                start = cursor.coerceIn(segStartMs, segEndMs)
                end = if (i == rawLines.lastIndex) segEndMs else (start + dur).coerceIn(start, segEndMs)
            }
            lines.add(TranscriptLine(start, max(start, end), rl.text))
            cursor = max(cursor, end)
            charsSoFar += rl.text.length
        }

        val raw = RawAnalysis(
            topic = obj.optString("topic", "").trim().uppercase(),
            intent = obj.optString("intent", "").trim().uppercase(),
            priority = obj.optString("priority", "").trim().uppercase(),
            needReminder = obj.optBoolean("needReminder", false)
        )
        return Result(lines, raw)
    }

    /** 结构化“无音频”标记：仅当返回明确给出否定布尔值时才判为无输入。 */
    private fun metadataSaysNoAudio(obj: JSONObject): Boolean {
        for (k in listOf("hasAudio", "audioReceived", "audioProvided", "audioDetected")) {
            if (!obj.has(k) || obj.isNull(k)) continue
            val v = obj.opt(k)
            if (v is Boolean && !v) return true
            if (v is String && v.equals("false", ignoreCase = true)) return true
        }
        return obj.has("noAudio") && obj.optBoolean("noAudio", false)
    }

    /**
     * 整段文本为“无音频/不可转写”占位才判定；必须同时满足无输入表述 + 音频词 +（无法转写/检测不到/仅 bare 失败短句）。
     * 不因真实话语中包含“没有声音/转写”等单个词就判失败；带其他内容的长句保留为真实话语。
     */
    private fun isNoAudioPlaceholder(rawText: String): Boolean {
        val trimmed = rawText.trim().trim { it in "。.!！?？,，;；:： \t\r\n" }
        if (trimmed.isEmpty()) return false
        val compact = trimmed.replace(Regex("\\s+"), "").lowercase()
        if (compact in STOCK_BARE_FAILURE) return true
        if (STOCK_NO_INPUT_ONLY.matches(compact)) return true
        if (STOCK_ENGLISH_NO_AUDIO.matches(trimmed)) return true
        if (STOCK_ENGLISH_UNABLE.matches(trimmed)) return true
        if (compact.length > 48) return false
        val startsNoInput = STOCK_NO_AUDIO_PREFIX.any { compact.startsWith(it) }
        val startsDetect = STOCK_DETECT_PREFIX.any { compact.startsWith(it) }
        val hasAudioWord = STOCK_AUDIO_WORD.any { compact.contains(it) }
        val hasFailureWord = compact.contains("无法转写") || compact.contains("无法识别") ||
            compact.contains("无法转录") || compact.contains("不能转写") || compact.contains("不能识别") ||
            compact.contains("无法处理") || compact.contains("不能处理") || compact.contains("未能转写") ||
            compact.contains("未能识别") || compact.contains("转写") || compact.contains("识别")
        return startsNoInput && hasAudioWord && (hasFailureWord || startsDetect)
    }
}
