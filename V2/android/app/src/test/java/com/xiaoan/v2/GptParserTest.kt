package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** 模型 JSON 解析与“模型失败可见 / 不使用模型 summary”测试。 */
class GptParserTest {
    @Test
    fun parsesTranscriptAndRawFieldsWithoutUsingModelSummary() {
        val content = """
            {"needReminder":true,"topic":"repair","intent":"open","priority":"normal",
             "summary":"客厅灯坏了，旧鞋磨脚的事也别告诉小杰（模型自由文本）",
             "transcript":[
               {"startMs":0,"endMs":1500,"text":"客厅灯坏了好几天，"},
               {"startMs":1500,"endMs":3200,"text":"旧鞋磨脚的事别告诉小杰。"}
             ]}
        """.trimIndent()
        val result = GptParser.parse(content, 1000L, 5000L)
        assertEquals(2, result.lines.size)
        assertEquals("客厅灯坏了好几天，", result.lines[0].text)
        assertEquals(1000L, result.lines[0].startMs)
        assertEquals(2500L, result.lines[0].endMs)
        assertEquals("旧鞋磨脚的事别告诉小杰。", result.lines[1].text)
        assertEquals(4200L, result.lines[1].endMs)

        val raw = result.raw
        assertEquals("REPAIR", raw.topic)
        assertEquals("OPEN", raw.intent)
        assertEquals("NORMAL", raw.priority)
        assertTrue(raw.needReminder)

        val kind = PrivacyPolicy.classify(raw)
        val outboundSummary = PrivacyPolicy.summaryFor(kind)
        assertEquals(PrivacyPolicy.EventKind.NORMAL_OPEN, kind)
        assertEquals("家里可能需要修灯，方便时联系确认。", outboundSummary)
        assertFalse(outboundSummary.contains("旧鞋"))
    }

    @Test
    fun safetyWithDenyIsStillUrgentAndFixedMinimalTemplate() {
        val content = """
            {"needReminder":false,"topic":"URGENT","intent":"DENY","priority":"URGENT",
             "summary":"有人摔倒了，别告诉孩子（模型文本）",
             "transcript":[{"startMs":0,"endMs":900,"text":"我摔倒了，起不来。"}]}
        """.trimIndent()
        val result = GptParser.parse(content, 0L, 1200L)
        val kind = PrivacyPolicy.classify(result.raw)
        assertEquals(PrivacyPolicy.EventKind.URGENT, kind)
        assertEquals("老人端检测到可能的安全求助，请立即联系确认。", PrivacyPolicy.summaryFor(kind))
        assertFalse(PrivacyPolicy.summaryFor(kind).contains("旧鞋"))
    }

    @Test
    fun missingTimingIsDistributedWithinSegment() {
        val content = """{"needReminder":false,"topic":"OTHER","intent":"IGNORE","priority":"NORMAL","transcript":"第一句。第二句。"}""".trimIndent()
        val result = GptParser.parse(content, 0L, 2000L)
        assertEquals(1, result.lines.size)
        assertEquals(0L, result.lines[0].startMs)
        assertEquals(2000L, result.lines[0].endMs)
    }

    @Test
    fun invalidJsonOrMissingTranscriptIsVisibleFailure() {
        assertThrows(IOException::class.java) { GptParser.parse("not a json at all", 0L, 1000L) }
        assertThrows(IOException::class.java) { GptParser.parse("", 0L, 1000L) }
        assertThrows(IOException::class.java) {
            GptParser.parse("""{"topic":"REPAIR","intent":"OPEN","priority":"NORMAL"}""", 0L, 1000L)
        }
        assertThrows(IOException::class.java) {
            GptParser.parse("""{"topic":"REPAIR","intent":"OPEN","transcript":[]}""", 0L, 1000L)
        }
        assertThrows(IOException::class.java) {
            GptParser.parse("""{"topic":"REPAIR","intent":"OPEN","transcript":"   "}""", 0L, 1000L)
        }
    }

    @Test
    fun transcriptTimesAreClampedToSegment() {
        val content = """{"topic":"REPAIR","intent":"OPEN","priority":"NORMAL","needReminder":true,
            "transcript":[{"startMs":-200,"endMs":99999,"text":"灯坏了"}]}"""
        val result = GptParser.parse(content, 100L, 900L)
        assertEquals(100L, result.lines[0].startMs)
        assertEquals(900L, result.lines[0].endMs)
        assertEquals(1, result.lines.size)
    }

    @Test
    fun zeroDurationNoAudioPlaceholderIsRecognitionFailure() {
        // A20/2 真实返回形状：transcript 数组存在，但 startMs=endMs=0，占位文本无真实语音时长。
        val content = """{"needReminder":false,"topic":"OTHER","intent":"IGNORE","priority":"NORMAL",
            "summary":"无音频","transcript":[{"startMs":0,"endMs":0,"text":"未收到音频，无法转写。"}]}"""
        assertThrows(IOException::class.java) { GptParser.parse(content, 100L, 3000L) }
        assertThrows(IOException::class.java) { GptParser.parse(content.replace("0,\"endMs\":0", "500,\"endMs\":500"), 100L, 3000L) }
    }

    @Test
    fun bareNoAudioPlaceholdersWithoutTimingAreRecognitionFailure() {
        for (t in listOf("未收到音频，无法转写。", "未提供音频，无法转写。", "未收到音频", "未检测到有效语音", "无法转写", "未收到任何音频。")) {
            val content = """{"needReminder":false,"topic":"OTHER","intent":"IGNORE","priority":"NORMAL","transcript":${org.json.JSONObject.quote(t)}}"""
            assertThrows("应为识别失败: $t", IOException::class.java) { GptParser.parse(content, 0L, 2000L) }
        }
    }

    @Test
    fun placeholderWithFabricatedPositiveTimingIsStillRecognitionFailure() {
        val content = """{"needReminder":false,"topic":"OTHER","intent":"IGNORE","priority":"NORMAL",
            "transcript":[{"startMs":0,"endMs":1800,"text":"未提供音频，无法转写。"}]}"""
        assertThrows(IOException::class.java) { GptParser.parse(content, 0L, 3000L) }
    }

    @Test
    fun noAudioMetadataFlagIsRecognitionFailureEvenWithTimedText() {
        val content = """{"hasAudio":false,"needReminder":false,"topic":"OTHER","intent":"IGNORE","priority":"NORMAL",
            "transcript":[{"startMs":0,"endMs":1500,"text":"客厅灯坏了"}]}"""
        assertThrows(IOException::class.java) { GptParser.parse(content, 0L, 3000L) }
        val content2 = """{"audioReceived":false,"needReminder":true,"topic":"REPAIR","intent":"OPEN","priority":"NORMAL",
            "transcript":[{"startMs":0,"endMs":1500,"text":"客厅灯坏了"}]}"""
        assertThrows(IOException::class.java) { GptParser.parse(content2, 0L, 3000L) }
    }

    @Test
    fun realSpeechContainingAudioWordsIsNotRejectedBySingleWordRule() {
        val content = """{"needReminder":true,"topic":"REPAIR","intent":"OPEN","priority":"NORMAL",
            "transcript":[
              {"startMs":0,"endMs":1500,"text":"电视没有声音了，客厅的灯也坏了，你来看看。"},
              {"startMs":1500,"endMs":3200,"text":"旧鞋磨脚的事别告诉小杰。"}
            ]}"""
        val result = GptParser.parse(content, 1000L, 5000L)
        assertEquals(2, result.lines.size)
        assertTrue(result.lines[0].text.contains("没有声音"))
        assertTrue(result.lines[1].text.contains("旧鞋"))
    }

    @Test
    fun realSpeechMentioningPlaceholderPhraseInsideLongerSentenceIsAccepted() {
        val content = """{"needReminder":true,"topic":"REPAIR","intent":"OPEN","priority":"NORMAL",
            "transcript":[{"startMs":0,"endMs":2600,"text":"刚才手机未收到音频，无法转写，但客厅灯坏了，你来看看。"}]}"""
        val result = GptParser.parse(content, 0L, 4000L)
        assertEquals(1, result.lines.size)
        assertEquals(PrivacyPolicy.EventKind.NORMAL_OPEN, PrivacyPolicy.classify(result.raw))
    }
}
