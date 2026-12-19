package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A-r4 LIVE 硬门槛：强制真实模式、缺配置/权限明确提示、界面文案去调试化。 */
class RealModePolicyTest {
    private fun cfg(
        server: String = "http://127.0.0.1:8000",
        token: String = "elder-test-token",
        endpoint: String = "https://example.test/v1/chat/completions",
        model: String = "model-test",
        key: String = "key-test"
    ) = AppConfig(server, token, "", endpoint, model, key, gptMock = false)

    @Test
    fun completeRealConfigAndMicHasNoMissing() {
        val m = RealModeGate.missing(cfg(), micGranted = true)
        assertTrue(m.none)
        assertFalse(m.any)
        assertEquals("", RealModeGate.summary(m))
    }

    @Test
    fun missingModelFieldsAndTokenAreAllReported() {
        val m = RealModeGate.missing(cfg(token = "", endpoint = "", model = "", key = ""), micGranted = true)
        assertFalse(m.none)
        assertEquals(
            listOf(RealModeGate.ELDER_TOKEN, RealModeGate.ENDPOINT, RealModeGate.MODEL, RealModeGate.API_KEY),
            m.config
        )
        assertFalse(m.mic)
        assertTrue(RealModeGate.summary(m).contains("设置"))
    }

    @Test
    fun invalidServerAndNonHttpEndpointRejected() {
        val m = RealModeGate.missing(cfg(server = "ftp://bad", endpoint = "ws://bad"), micGranted = true)
        assertTrue(RealModeGate.SERVER in m.config)
        assertTrue(RealModeGate.ENDPOINT in m.config)
    }

    @Test
    fun micPermissionMissingBlocksEvenWithCompleteConfig() {
        val m = RealModeGate.missing(cfg(), micGranted = false)
        assertTrue(m.config.isEmpty())
        assertTrue(m.mic)
        assertTrue(RealModeGate.summary(m).contains("麦克风"))
    }

    @Test
    fun missingConfigAndMicKeepsBothInSummary() {
        val m = RealModeGate.missing(cfg(key = ""), micGranted = false)
        assertTrue(RealModeGate.API_KEY in m.config)
        assertTrue(m.mic)
        val s = RealModeGate.summary(m)
        assertTrue(s.contains("模型 API Key"))
        assertTrue(s.contains("麦克风"))
        assertTrue(s.contains("设置"))
    }

    @Test
    fun humanErrorDoesNotExposeTechnicalTokens() {
        val msg = HumanText.error("模型失败：模型响应缺少转写")
        assertTrue(msg.contains("模型识别失败"))
        assertFalse(msg.contains("eventId"))
        assertFalse(msg.contains("reminderId"))
        assertFalse(msg.contains("HTTP"))
        assertTrue(HumanText.error("开始前还需完成：模型 ID。请到“设置”填写真实模型配置。").startsWith("开始前还需"))
        assertEquals("", HumanText.error(""))
    }

    @Test
    fun outcomeLabelsAreHumanFriendly() {
        assertEquals("已发送提醒 · 仅摘要给家人", HumanText.outcomeLabel("sent_created", false))
        assertEquals("已发送安全求助 · 家人会立即收到", HumanText.outcomeLabel("sent_created", true))
        assertEquals("已在本机拦截 · 未发送", HumanText.outcomeLabel("local_blocked", false))
        assertEquals("模型识别失败 · 未发送", HumanText.outcomeLabel("model_failed", false))
        assertEquals("未生成提醒", HumanText.outcomeLabel("ignored", false))
        for (o in listOf("sent_created", "sent_resolved", "sent_revoked", "send_failed_retrying", "local_blocked", "model_failed", "ignored")) {
            val label = HumanText.outcomeLabel(o, false)
            assertFalse(label.contains("eventId"))
            assertFalse(label.contains("reminderId"))
            assertFalse(label.contains("CREATED"))
            assertFalse(label.contains("REVOKED"))
        }
    }
}
