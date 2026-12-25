package com.xiaoan.v2

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 问小安：危险问题分析、固定模板推送与本地兜底。 */
class QuestionSafetyTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(elderToken: String = "elder-demo-token") = AppConfig(
        serverBaseUrl = server.url("/").toString().trimEnd('/'),
        elderToken = elderToken,
        familyToken = "family-demo-token"
    )

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse().setResponseCode(code)
            .addHeader("Content-Type", "application/json")
            .setBody(body)

    @Test
    fun parsesPlainJsonReply() {
        val v = QuestionSafety.parseModelReply(
            """{"answer":"先离开现场，拨打 119。","danger":true}""",
            "着火了"
        )
        assertEquals("先离开现场，拨打 119。", v.answer)
        assertTrue(v.dangerous)
    }

    @Test
    fun parsesFencedJsonAndBracesInsideAnswer() {
        val raw = "好的：\n```json\n{\"answer\":\"别慌，说 {重点} 就行\",\"danger\":false}\n```\n以上。"
        val v = QuestionSafety.parseModelReply(raw, "今天天气怎么样")
        assertEquals("别慌，说 {重点} 就行", v.answer)
        assertFalse(v.dangerous)
    }

    @Test
    fun modelFalseWinsForNormalAndHypotheticalQuestions() {
        val v = QuestionSafety.parseModelReply(
            """{"answer":"假设的问题可以先了解逃生知识。","danger":false}""",
            "如果着火了怎么办"
        )
        assertFalse(v.dangerous)

        val v2 = QuestionSafety.parseModelReply(
            """{"answer":"不清楚。","danger":false}""",
            "我胸痛"
        )
        assertFalse("模型给出明确结构化判断时以模型为准", v2.dangerous)
    }

    @Test
    fun missingOrStringDangerFallsBackToLocalSignals() {
        val missing = QuestionSafety.parseModelReply("""{"answer":"快离开。"}""", "家里着火了")
        assertTrue(missing.dangerous)

        val strTrue = QuestionSafety.parseModelReply("""{"answer":"快离开。","danger":"true"}""", "没事")
        assertTrue(strTrue.dangerous)

        val strFalse = QuestionSafety.parseModelReply("""{"answer":"多喝水。","danger":"false"}""", "有点渴")
        assertFalse(strFalse.dangerous)
    }

    @Test
    fun plainTextReplyKeepsAnswerAndUsesLocalFallback() {
        val v = QuestionSafety.parseModelReply("我不知道，快打 120。", "胸口疼得厉害，喘不上气")
        assertEquals("我不知道，快打 120。", v.answer)
        assertTrue(v.dangerous)

        val normal = QuestionSafety.parseModelReply("今天晴。", "今天天气怎么样")
        assertEquals("今天晴。", normal.answer)
        assertFalse(normal.dangerous)
    }

    @Test
    fun jsonWithoutAnswerGivesSafeFallback() {
        val v = QuestionSafety.parseModelReply("""{"danger":true}""", "我摔倒了")
        assertEquals("没有收到有效回答，请稍后再试。", v.answer)
        assertTrue(v.dangerous)

        val blank = QuestionSafety.parseModelReply("   ", "你好")
        assertTrue(blank.answer.isNotBlank())
        assertFalse(blank.answer.contains("null"))
    }

    @Test
    fun extractJsonObjectHandlesEscapedQuotesAndLeadingText() {
        val obj = QuestionSafety.extractJsonObject("说明 {\"answer\":\"他说\\\"快走\\\"\",\"danger\":true}")
        assertNotNull(obj)
        assertEquals("他说\"快走\"", obj!!.optString("answer"))
        assertNull(QuestionSafety.extractJsonObject("没有 JSON"))
    }

    @Test
    fun localSignalsDetectRealDangerAndIgnoreHypotheticals() {
        for (q in listOf(
            "着火了", "家里煤气泄漏了", "我摔倒了起不来", "胸口疼得厉害",
            "喘不上气", "我不想活了", "老伴晕倒了叫不醒", "吃错药了怎么办"
        )) {
            assertTrue("应判为危险: $q", QuestionSafety.looksDangerous(q))
        }
        for (q in listOf(
            "今天天气怎么样", "如果着火了怎么办", "假如家里漏气了要怎么关阀门",
            "邻居家着火了怎么办", "给我讲个故事", "电费怎么交"
        )) {
            assertFalse("不应判为危险: $q", QuestionSafety.looksDangerous(q))
        }
    }

    @Test
    fun alertRequestUsesFixedTemplateAndCarriesNoQuestionText() {
        val req = QuestionSafety.buildAlertRequest("evt-9")
        assertEquals("evt-9", req.eventId)
        assertEquals("evt-9", req.sessionId)
        assertTrue(req.needReminder)
        assertEquals("URGENT", req.topic)
        assertEquals("ALERT", req.intent)
        assertEquals("URGENT", req.priority)
        assertEquals(PrivacyPolicy.SUMMARY_URGENT, req.summary)
        assertEquals(QuestionSafety.SOURCE, req.source)
        val body = Net.buildReportBody(req, ReportSegment("2026-12-19T09:00:00Z", 0, 0)).toString()
        assertFalse(body.contains("提问"))
        assertFalse(body.contains("transcript"))

        // 与后端 validation.py 的固定模板一致
        assertEquals("老人端检测到可能的安全求助，请立即联系确认。", req.summary)
    }

    @Test
    fun eventDetailsAndLegacyFallbackShareOneId() {
        server.enqueue(jsonResponse("""{"error":"invalid_request"}""", 422))
        server.enqueue(jsonResponse("""{"eventId":"x","result":"CREATED","reminderId":"r-7"}"""))
        assertTrue(QuestionSafety.pushDanger(config(), question = "刚才我在卫生间摔倒了，起不来，电话13812345678"))
        val first = JSONObject(server.takeRequest().body.readUtf8())
        val second = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("刚才 · 卫生间｜求助中提到有人摔倒，无法自行起身。请立即联系，确认能否回应、身边是否有人。", first.getString("summary"))
        assertFalse(first.toString().contains("13812345678"))
        assertEquals(first.getString("eventId"), second.getString("eventId"))
        assertEquals(PrivacyPolicy.SUMMARY_URGENT, second.getString("summary"))
    }

    @Test
    fun pushDangerSendsFixedAlertAndParsesCreated() {
        server.enqueue(jsonResponse("""{"eventId":"x","result":"CREATED","reminderId":"r-7"}"""))
        assertTrue(QuestionSafety.pushDanger(config(), maxAttempts = 2, backoffMs = 0L))
        val sent = server.takeRequest()
        assertEquals("/api/v1/voice/reports", sent.path)
        assertEquals("Bearer elder-demo-token", sent.getHeader("Authorization"))
        val body = JSONObject(sent.body.readUtf8())
        assertEquals("ALERT", body.getString("intent"))
        assertEquals("URGENT", body.getString("topic"))
        assertEquals("URGENT", body.getString("priority"))
        assertEquals(PrivacyPolicy.SUMMARY_URGENT, body.getString("summary"))
        assertEquals(QuestionSafety.SOURCE, body.getString("source"))
        assertTrue(body.getBoolean("needReminder"))
    }

    @Test
    fun pushDangerRetriesSameEventIdOn5xx() {
        server.enqueue(jsonResponse("""{"error":"server_error"}""", 500))
        server.enqueue(jsonResponse("""{"eventId":"x","result":"CREATED","reminderId":"r-8"}"""))
        assertTrue(QuestionSafety.pushDanger(config(), maxAttempts = 2, backoffMs = 0L))
        val first = JSONObject(server.takeRequest().body.readUtf8())
        val second = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(first.getString("eventId"), second.getString("eventId"))
        assertEquals(first.getString("sessionId"), second.getString("sessionId"))
    }

    @Test
    fun pushDangerDoesNotRetry4xxAndFailsWhenUnconfigured() {
        server.enqueue(jsonResponse("""{"error":"unauthorized"}""", 401))
        assertFalse(QuestionSafety.pushDanger(config(), maxAttempts = 3, backoffMs = 0L))
        assertEquals(1, server.requestCount)

        assertFalse(QuestionSafety.pushDanger(config(elderToken = ""), maxAttempts = 2, backoffMs = 0L))
        assertFalse(QuestionSafety.canPush(AppConfig("ftp://bad", "token", "")))
        assertTrue(QuestionSafety.canPush(config()))
    }

    @Test
    fun parsesOperateFlagAndForcesFalseWhenDangerous() {
        val v = QuestionSafety.parseModelReply(
            """{"answer":"好的，小安来帮你操作手机","danger":false,"operate":true}""", "帮我打开无线网络"
        )
        assertTrue(v.operate)
        assertFalse(v.dangerous)

        val danger = QuestionSafety.parseModelReply(
            """{"answer":"快离开现场","danger":true,"operate":true}""", "着火了"
        )
        assertTrue(danger.dangerous)
        assertFalse("危险问题优先，不能同时操作屏幕", danger.operate)

        val missing = QuestionSafety.parseModelReply("""{"answer":"好的","danger":false}""", "把声音调大")
        assertTrue(missing.operate)

        val normal = QuestionSafety.parseModelReply("""{"answer":"今天晴","danger":false}""", "今天天气怎么样")
        assertFalse(normal.operate)
    }

    @Test
    fun parsesAssistFlagAndFamilyHelpFallback() {
        val v = QuestionSafety.parseModelReply(
            """{"answer":"好的，我已经把这件事告诉家人，请稍等","danger":false,"operate":false,"assist":true}""",
            "叫女儿来帮我"
        )
        assertTrue(v.assist)
        assertFalse(v.operate)

        val explicitFalse = QuestionSafety.parseModelReply(
            """{"answer":"好的","danger":false,"operate":false,"assist":false}""", "叫女儿来帮我"
        )
        assertFalse(explicitFalse.assist)

        val danger = QuestionSafety.parseModelReply(
            """{"answer":"快离开现场","danger":true,"operate":false,"assist":true}""", "摔倒了，叫女儿来"
        )
        assertTrue(danger.dangerous)
        assertFalse("危险已通过 danger 提醒家人，不再重复发协助请求", danger.assist)

        val missing = QuestionSafety.parseModelReply(
            """{"answer":"好的","danger":false,"operate":false}""", "叫儿子过来帮我"
        )
        assertTrue(missing.assist)

        val operate = QuestionSafety.parseModelReply(
            """{"answer":"好的","danger":false,"operate":true}""", "帮我打开无线网络"
        )
        assertFalse(operate.assist)

        for (q in listOf("叫女儿来帮我", "让儿子帮我处理", "找家人来帮忙", "我不方便，叫孩子来看看", "帮我告诉家人我需要帮忙")) {
            assertTrue("应识别为向家人求助: $q", QuestionSafety.looksFamilyHelp(q))
        }
        for (q in listOf("今天天气怎么样", "女儿的电话是多少", "帮我打开无线设置", "给儿子发个红包", "怎么用手机")) {
            assertFalse("不应识别为向家人求助: $q", QuestionSafety.looksFamilyHelp(q))
        }
    }

    @Test
    fun parsesRememberFieldForLongTermMemory() {
        val v = QuestionSafety.parseModelReply(
            """{"answer":"好的，我记住了","danger":false,"operate":false,"assist":false,"remember":"女儿叫小丽"}""",
            "我女儿叫小丽"
        )
        assertEquals("女儿叫小丽", v.remember)
        val empty = QuestionSafety.parseModelReply(
            """{"answer":"今天晴","danger":false,"operate":false,"assist":false,"remember":""}""", "今天天气怎么样"
        )
        assertEquals("", empty.remember)
        val missing = QuestionSafety.parseModelReply("""{"answer":"好的","danger":false}""", "你好")
        assertEquals("", missing.remember)
    }

    @Test
    fun friendlyErrorsHideTechnicalDetails() {
        assertTrue(QuestionSafety.friendlyModelError(java.io.IOException("模型请求失败（HTTP 500）")).contains("模型请求失败"))
        assertTrue(QuestionSafety.friendlyModelError(java.io.IOException("模型请求失败（HTTP 401）")).contains("授权"))
        assertTrue(QuestionSafety.friendlyModelError(IllegalArgumentException("x")).contains("开发设置"))
        assertTrue(QuestionSafety.friendlyModelError(java.net.SocketTimeoutException("x")).contains("超时"))
        assertFalse(QuestionSafety.friendlyModelError(RuntimeException("x")).contains("Exception"))
    }

    @Test
    fun duplicateResultCountsAsAlreadyPushed() {
        server.enqueue(jsonResponse("""{"eventId":"x","result":"DUPLICATE","reminderId":"r-9"}"""))
        assertTrue(QuestionSafety.pushDanger(config(), maxAttempts = 2, backoffMs = 0L))
        assertEquals(1, server.requestCount)
    }
}
