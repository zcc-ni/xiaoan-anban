package com.xiaoan.v2

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 小安“家人协助 / 屏幕操作”后端接口（/api/v1/assist/…）：
 * - 老人端：requestHelp 把需求发给家人；pollScreenControl / ackScreenControl 接收并回报“家人启动的 AI 控屏”任务；
 * - 子女端：listScreenRequests / startScreenRequest / screenStatus 查看老人发来的需求、启动 AI 控屏并查看结果。
 * 老人未主动发起需求时，后端没有可启动的记录；子女端无法凭空启动。
 */
object AssistRemote {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    // 联网搜索 + 天气 + 模型生成可能耗时约 10~25 秒，单独用更长的超时（不阻塞其他接口）。
    private val askHttp: OkHttpClient by lazy {
        Net.http.newBuilder()
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(50, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 问小安（普通问题）：由家庭后端自动联网搜索、结合机主位置（GPS/长期记忆）生成回答。
     * 请求体 {"question": ..., "city": ...}；返回 {"content": 模型 JSON 原文, "city": 从问题中识别到的城市, "searched": 是否联网搜索}。
     */
    fun askWithSearch(
        config: AppConfig,
        question: String,
        city: String = "",
        memoryContext: JSONObject? = null
    ): JSONObject {
        val body = JSONObject().put("question", question)
        if (city.isNotBlank()) body.put("city", city)
        // 连续对话 + 长期记忆上下文：后端会交给模型先查记忆、解析指代再回答。
        memoryContext?.optJSONArray("history")?.let { body.put("history", it) }
        memoryContext?.optJSONArray("memory")?.let { body.put("memory", it) }
        memoryContext?.optJSONArray("related")?.let { body.put("related", it) }
        val request = Request.Builder()
            .url(Net.baseUrl(config) + "/api/v1/ask")
            .header("Authorization", "Bearer ${config.elderToken.trim()}")
            .post(body.toString().toRequestBody(JSON))
            .build()
        askHttp.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val obj = try {
                JSONObject(text)
            } catch (_: Exception) {
                JSONObject()
            }
            if (!resp.isSuccessful) throw HttpOpException(resp.code, obj.optString("error", "http_${resp.code}"))
            return obj
        }
    }

    private fun post(config: AppConfig, token: String, op: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(Net.baseUrl(config) + "/api/v1/assist/" + op)
            .header("Authorization", "Bearer ${token.trim()}")
            .post(body.toString().toRequestBody(JSON))
            .build()
        Net.http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val obj = try {
                JSONObject(text)
            } catch (_: Exception) {
                JSONObject()
            }
            if (!resp.isSuccessful) {
                throw HttpOpException(resp.code, obj.optString("error", "http_${resp.code}"))
            }
            return obj
        }
    }

    /** 老人端：把一条需求发给子女（子女看到后才能启动 AI 控屏）。 */
    fun requestHelp(config: AppConfig, text: String): JSONObject =
        post(config, config.elderToken, "screen_request",
            JSONObject().put("protocol", "screen-v1").put("text", text))

    /** 老人端（ElderService 轮询）：领取子女已启动的控屏任务；没有时返回 {}。 */
    fun pollScreenControl(config: AppConfig): JSONObject =
        post(config, config.elderToken, "screen_poll", JSONObject())

    /** 老人端：回报控屏结果 DONE / FAILED / STOPPED。 */
    fun ackScreenControl(config: AppConfig, requestId: String, state: String, note: String): JSONObject =
        post(config, config.elderToken, "screen_ack",
            JSONObject().put("requestId", requestId).put("state", state).put("note", note.take(160)))

    /** 子女端：查看老人发来的需求列表。 */
    fun listScreenRequests(config: AppConfig): JSONArray =
        post(config, config.familyToken, "screen_list", JSONObject()).optJSONArray("items") ?: JSONArray()

    /** 子女端：对一条老人需求启动 AI 控屏。 */
    fun startScreenRequest(config: AppConfig, requestId: String): JSONObject =
        post(config, config.familyToken, "screen_start", JSONObject().put("requestId", requestId))

    /** 子女端：查询某条需求的 AI 控屏状态。 */
    fun screenStatus(config: AppConfig, requestId: String): JSONObject =
        post(config, config.familyToken, "screen_status", JSONObject().put("requestId", requestId))
}
