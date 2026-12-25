package com.xiaoan.v2

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ReportSegment(
    val startedAt: String,
    val startMs: Long,
    val endMs: Long
)

data class VoiceReportRequest(
    val eventId: String,
    val sessionId: String,
    val needReminder: Boolean,
    val topic: String,
    val intent: String,
    val priority: String,
    val summary: String,
    val targetReminderId: String? = null,
    val version: Int = 1,
    val source: String = "android_mic"
)

data class VoiceReportResult(
    val eventId: String,
    val result: String,
    val reminderId: String?
)

data class InboxItem(
    val id: String,
    val category: String,
    val summary: String,
    val status: String,
    val createdAt: String,
    val priority: String
)

data class FollowUpResult(
    val id: String,
    val status: String
)

class HttpOpException(
    val code: Int,
    val error: String,
    message: String = "HTTP $code ($error)"
) : IOException(message)

/**
 * 接口基线 01 的 Android 客户端。
 * - 上报只发送允许的字段，绝不发送音频、完整转写或未知字段；
 * - targetReminderId 只在 RESOLVED / DENY 且非空时发送；
 * - 错误响应统一解析为 HttpOpException(code, error)。
 */
object Net {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun baseUrl(config: AppConfig): String {
        val base = config.serverBaseUrl.trim().trimEnd('/')
        require(base.startsWith("http://") || base.startsWith("https://")) {
            "服务端地址必须以 http:// 或 https:// 开头"
        }
        return base
    }

    fun buildReportBody(request: VoiceReportRequest, segment: ReportSegment): JSONObject {
        val body = JSONObject()
            .put("eventId", request.eventId)
            .put("sessionId", request.sessionId)
            .put("version", request.version)
            .put("source", request.source)
            .put(
                "segment",
                JSONObject()
                    .put("startedAt", segment.startedAt)
                    .put("startMs", segment.startMs)
                    .put("endMs", segment.endMs)
            )
            .put("needReminder", request.needReminder)
            .put("topic", request.topic)
            .put("intent", request.intent)
            .put("priority", request.priority)
            .put("summary", request.summary)
        val target = request.targetReminderId?.trim().orEmpty()
        if ((request.intent == "RESOLVED" || request.intent == "DENY") && target.isNotEmpty()) {
            body.put("targetReminderId", target)
        }
        return body
    }

    fun postVoiceReport(
        config: AppConfig,
        request: VoiceReportRequest,
        segment: ReportSegment
    ): VoiceReportResult {
        val body = buildReportBody(request, segment)
        val httpRequest = Request.Builder()
            .url(baseUrl(config) + "/api/v1/voice/reports")
            .header("Authorization", "Bearer ${config.elderToken.trim()}")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val text = try {
            executeJson(httpRequest)
        } catch (e: HttpOpException) {
            // 旧后端只接受固定 ALERT。保留同一事件 ID，避免升级期间丢失紧急提醒。
            if (e.code != 422 || request.intent != "ALERT" || request.summary == PrivacyPolicy.SUMMARY_URGENT) throw e
            return postVoiceReport(config, request.copy(summary = PrivacyPolicy.SUMMARY_URGENT), segment)
        }
        val obj = JSONObject(text)
        val result = obj.optString("result", "")
        if (result.isBlank()) throw IOException("上报响应缺少 result")
        val reminderId = if (obj.isNull("reminderId")) {
            null
        } else {
            obj.optString("reminderId", "").trim().ifEmpty { null }
        }
        return VoiceReportResult(
            eventId = obj.optString("eventId", request.eventId),
            result = result,
            reminderId = reminderId
        )
    }

    data class FamilyOverview(val items: List<InboxItem>, val weekly: String)

    // Background notifications compare only real event summaries, never changing counters.
    fun getInbox(config: AppConfig): List<InboxItem> = getFamilyOverview(config, false).items

    fun getFamilyOverview(config: AppConfig, includeWeekly: Boolean = true): FamilyOverview {
        val httpRequest = Request.Builder()
            .url(baseUrl(config) + "/api/v1/inbox")
            .apply { if (includeWeekly) header("X-Xiaoan-Care", "weekly") }
            .header("Authorization", "Bearer ${config.familyToken.trim()}")
            .get()
            .build()
        val obj = JSONObject(executeJson(httpRequest))
        val items = obj.optJSONArray("items") ?: throw IOException("inbox 响应缺少 items")
        val out = ArrayList<InboxItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optString("id", "").trim()
            if (id.isEmpty()) continue
            out.add(
                InboxItem(
                    id = id,
                    category = item.optString("category", "OTHER"),
                    summary = item.optString("summary", ""),
                    status = item.optString("status", "OPEN"),
                    createdAt = item.optString("createdAt", ""),
                    priority = item.optString("priority", "NORMAL")
                )
            )
        }
        return FamilyOverview(out, obj.optString("weekly", ""))
    }

    fun followUp(config: AppConfig, reminderId: String): FollowUpResult {
        val id = reminderId.trim()
        require(id.isNotEmpty()) { "reminderId 不能为空" }
        val encoded = URLEncoder.encode(id, Charsets.UTF_8.name()).replace("+", "%20")
        val httpRequest = Request.Builder()
            .url(baseUrl(config) + "/api/v1/inbox/$encoded/follow-up")
            .header("Authorization", "Bearer ${config.familyToken.trim()}")
            .post("".toRequestBody(JSON))
            .build()
        val obj = JSONObject(executeJson(httpRequest))
        return FollowUpResult(
            id = obj.optString("id", id),
            status = obj.optString("status", "FOLLOWED_UP")
        )
    }

    fun checkHealth(config: AppConfig): Boolean {
        val httpRequest = Request.Builder()
            .url(baseUrl(config) + "/api/v1/health")
            .get()
            .build()
        val obj = JSONObject(executeJson(httpRequest))
        return obj.optBoolean("ok", false)
    }

    /** A30 子女端后台：WS /api/v1/child/stream；Bearer family token。 */
    fun wsUrl(config: AppConfig): String {
        val base = baseUrl(config)
        return when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> throw IllegalArgumentException("服务端地址必须以 http:// 或 https:// 开头")
        } + "/api/v1/child/stream"
    }

    private fun executeJson(request: Request): String {
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw parseError(response.code, text)
            return text
        }
    }

    private fun parseError(code: Int, text: String): HttpOpException {
        val error = try {
            JSONObject(text).optString("error", "")
        } catch (_: Exception) {
            ""
        }
        return HttpOpException(code, error.ifBlank { "http_$code" })
    }
}
