package com.xiaoan.v2

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 接口基线 01 的固定响应契约测试（JVM，MockWebServer，不连真机或真实后端）。 */
class NetTest {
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

    private fun config() = AppConfig(
        serverBaseUrl = server.url("/").toString().trimEnd('/'),
        elderToken = "elder-demo-token",
        familyToken = "family-demo-token"
    )

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse().setResponseCode(code)
            .addHeader("Content-Type", "application/json")
            .setBody(body)

    private fun report(
        eventId: String = "evt-1",
        intent: String,
        topic: String,
        priority: String,
        needReminder: Boolean,
        summary: String,
        target: String? = null
    ) = VoiceReportRequest(
        eventId = eventId,
        sessionId = "sess-1",
        needReminder = needReminder,
        topic = topic,
        intent = intent,
        priority = priority,
        summary = summary,
        targetReminderId = target
    )

    @Test
    fun reportOpenSendsOnlyAllowedFieldsAndParsesCreated() {
        server.enqueue(jsonResponse("""{"eventId":"evt-1","result":"CREATED","reminderId":"r-1"}"""))

        val result = Net.postVoiceReport(
            config(),
            report(
                intent = "OPEN",
                topic = "REPAIR",
                priority = "NORMAL",
                needReminder = true,
                summary = "家里可能需要修灯，方便时联系确认。",
                target = "should-not-be-sent-for-open"
            ),
            ReportSegment(startedAt = "2026-12-18T12:00:00Z", startMs = 0, endMs = 5600)
        )

        assertEquals("CREATED", result.result)
        assertEquals("evt-1", result.eventId)
        assertEquals("r-1", result.reminderId)

        val recorded = server.takeRequest()
        assertEquals("/api/v1/voice/reports", recorded.path)
        assertEquals("POST", recorded.method)
        assertEquals("Bearer elder-demo-token", recorded.getHeader("Authorization"))
        assertTrue(recorded.getHeader("Content-Type").orEmpty().startsWith("application/json"))

        val body = JSONObject(recorded.body.readUtf8())
        assertEquals(
            setOf(
                "eventId", "sessionId", "version", "source", "segment",
                "needReminder", "topic", "intent", "priority", "summary"
            ),
            body.keys().asSequence().toSet()
        )
        assertFalse(body.has("targetReminderId"))
        assertEquals("evt-1", body.getString("eventId"))
        assertEquals("sess-1", body.getString("sessionId"))
        assertEquals(1, body.getInt("version"))
        assertEquals("android_mic", body.getString("source"))
        assertTrue(body.getBoolean("needReminder"))
        assertEquals("REPAIR", body.getString("topic"))
        assertEquals("OPEN", body.getString("intent"))
        assertEquals("NORMAL", body.getString("priority"))
        assertEquals("家里可能需要修灯，方便时联系确认。", body.getString("summary"))
        val segment = body.getJSONObject("segment")
        assertEquals(setOf("startedAt", "startMs", "endMs"), segment.keys().asSequence().toSet())
        assertEquals("2026-12-18T12:00:00Z", segment.getString("startedAt"))
        assertEquals(0L, segment.getLong("startMs"))
        assertEquals(5600L, segment.getLong("endMs"))
        val raw = body.toString()
        assertFalse(raw.contains("audio"))
        assertFalse(raw.contains("transcript"))
        assertFalse(raw.contains("should-not-be-sent-for-open"))
    }

    @Test
    fun resolvedAndDenyIncludeTargetAndAllowNullReminderId() {
        server.enqueue(jsonResponse("""{"eventId":"evt-r","result":"RESOLVED","reminderId":null}"""))
        val resolved = Net.postVoiceReport(
            config(),
            report(
                eventId = "evt-r",
                intent = "RESOLVED",
                topic = "REPAIR",
                priority = "NORMAL",
                needReminder = false,
                summary = "",
                target = "r-1"
            ),
            ReportSegment(startedAt = "2026-12-18T12:00:05Z", startMs = 0, endMs = 2400)
        )
        assertEquals("RESOLVED", resolved.result)
        assertNull(resolved.reminderId)
        val resolvedBody = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("r-1", resolvedBody.getString("targetReminderId"))
        assertFalse(resolvedBody.getBoolean("needReminder"))
        assertEquals("", resolvedBody.getString("summary"))
        assertEquals("RESOLVED", resolvedBody.getString("intent"))
        assertEquals(
            setOf(
                "eventId", "sessionId", "version", "source", "segment",
                "needReminder", "topic", "intent", "priority", "summary", "targetReminderId"
            ),
            resolvedBody.keys().asSequence().toSet()
        )

        server.enqueue(jsonResponse("""{"eventId":"evt-d","result":"REVOKED","reminderId":null}"""))
        val denied = Net.postVoiceReport(
            config(),
            report(
                eventId = "evt-d",
                intent = "DENY",
                topic = "REPAIR",
                priority = "NORMAL",
                needReminder = false,
                summary = "",
                target = "r-2"
            ),
            ReportSegment(startedAt = "2026-12-18T12:00:08Z", startMs = 0, endMs = 2400)
        )
        assertEquals("REVOKED", denied.result)
        assertNull(denied.reminderId)
        val denyBody = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("r-2", denyBody.getString("targetReminderId"))
        assertEquals("DENY", denyBody.getString("intent"))
    }

    @Test
    fun reportDuplicateAndErrorCodesAreVisibleToCaller() {
        server.enqueue(jsonResponse("""{"eventId":"evt-dup","result":"DUPLICATE","reminderId":"r-orig"}"""))
        val duplicate = Net.postVoiceReport(
            config(),
            report(
                eventId = "evt-dup",
                intent = "OPEN",
                topic = "REPAIR",
                priority = "NORMAL",
                needReminder = true,
                summary = "家里可能需要修灯，方便时联系确认。"
            ),
            ReportSegment(startedAt = "2026-12-18T12:00:00Z", startMs = 0, endMs = 5600)
        )
        assertEquals("DUPLICATE", duplicate.result)
        assertEquals("r-orig", duplicate.reminderId)

        for ((code, error) in listOf(401 to "unauthorized", 403 to "forbidden", 422 to "invalid_request")) {
            server.enqueue(jsonResponse("""{"error":"$error"}""", code))
            val ex = assertThrows(HttpOpException::class.java) {
                Net.postVoiceReport(
                    config(),
                    report(
                        intent = "OPEN",
                        topic = "REPAIR",
                        priority = "NORMAL",
                        needReminder = true,
                        summary = "家里可能需要修灯，方便时联系确认。"
                    ),
                    ReportSegment(startedAt = "2026-12-18T12:00:00Z", startMs = 0, endMs = 5600)
                )
            }
            assertEquals(code, ex.code)
            assertEquals(error, ex.error)
        }
        // 对重复提交的响应也走同一解析路径，服务端无需重复广播由后端保证。
        assertEquals(server.requestCount, 4)
    }

    @Test
    fun weeklyReportOnlyRequestedByForeground() {
        server.enqueue(jsonResponse("""{"items":[],"weekly":"近七天"}"""))
        assertEquals("近七天", Net.getFamilyOverview(config()).weekly)
        assertEquals("weekly", server.takeRequest().getHeader("X-Xiaoan-Care"))
        server.enqueue(jsonResponse("""{"items":[]}"""))
        assertTrue(Net.getInbox(config()).isEmpty())
        assertNull(server.takeRequest().getHeader("X-Xiaoan-Care"))
    }

    @Test
    fun inboxParsesItemsAndUsesFamilyBearer() {
        server.enqueue(
            jsonResponse(
                """{"items":[
                    {"id":"r-1","category":"REPAIR","summary":"家里可能需要修灯，方便时联系确认。","status":"OPEN","createdAt":"2026-12-18T12:00:00Z","priority":"NORMAL"},
                    {"id":"r-2","category":"URGENT","summary":"老人端检测到可能的安全求助，请立即联系确认。","status":"FOLLOWED_UP","createdAt":"2026-12-18T12:00:05Z","priority":"URGENT"}
                ]}"""
            )
        )
        val items = Net.getInbox(config())
        assertEquals(2, items.size)
        assertEquals("r-1", items[0].id)
        assertEquals("REPAIR", items[0].category)
        assertEquals("OPEN", items[0].status)
        assertEquals("NORMAL", items[0].priority)
        assertEquals("老人端检测到可能的安全求助，请立即联系确认。", items[1].summary)
        assertEquals("FOLLOWED_UP", items[1].status)
        assertEquals("URGENT", items[1].priority)

        val recorded = server.takeRequest()
        assertEquals("/api/v1/inbox", recorded.path)
        assertEquals("GET", recorded.method)
        assertEquals("Bearer family-demo-token", recorded.getHeader("Authorization"))

        server.enqueue(jsonResponse("""{"error":"unauthorized"}""", 401))
        val ex = assertThrows(HttpOpException::class.java) { Net.getInbox(config()) }
        assertEquals(401, ex.code)
        assertEquals("unauthorized", ex.error)
    }

    @Test
    fun followUpUsesEmptyPostBodyAndReports404() {
        server.enqueue(jsonResponse("""{"id":"r-1","status":"FOLLOWED_UP"}"""))
        val result = Net.followUp(config(), "r-1")
        assertEquals("r-1", result.id)
        assertEquals("FOLLOWED_UP", result.status)

        val recorded = server.takeRequest()
        assertEquals("/api/v1/inbox/r-1/follow-up", recorded.path)
        assertEquals("POST", recorded.method)
        assertEquals("Bearer family-demo-token", recorded.getHeader("Authorization"))
        assertEquals("", recorded.body.readUtf8())

        server.enqueue(jsonResponse("""{"error":"not_found"}""", 404))
        val ex = assertThrows(HttpOpException::class.java) { Net.followUp(config(), "r-gone") }
        assertEquals(404, ex.code)
        assertEquals("not_found", ex.error)
    }

    @Test
    fun healthNeedsNoAuthorizationAndInvalidBaseIsRejected() {
        server.enqueue(jsonResponse("""{"ok":true}"""))
        assertTrue(Net.checkHealth(config()))
        val recorded = server.takeRequest()
        assertEquals("/api/v1/health", recorded.path)
        assertEquals("GET", recorded.method)
        assertNull(recorded.getHeader("Authorization"))

        assertThrows(IllegalArgumentException::class.java) {
            Net.getInbox(
                AppConfig(
                    serverBaseUrl = "ftp://127.0.0.1:8000",
                    elderToken = "elder-demo-token",
                    familyToken = "family-demo-token"
                )
            )
        }
    }
}
