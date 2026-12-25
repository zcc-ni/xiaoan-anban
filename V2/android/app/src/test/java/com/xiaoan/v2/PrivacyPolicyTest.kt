package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A20 纯逻辑测试：安全优先、固定模板、3 秒窗口、目标唯一选择。 */
class PrivacyPolicyTest {
    private fun raw(topic: String, intent: String, priority: String, need: Boolean) =
        RawAnalysis(topic, intent, priority, need)

    @Test
    fun urgentAlwaysWinsEvenWithDenyOrResolved() {
        assertEquals(PrivacyPolicy.EventKind.URGENT, PrivacyPolicy.classify(raw("URGENT", "DENY", "URGENT", false)))
        assertEquals(PrivacyPolicy.EventKind.URGENT, PrivacyPolicy.classify(raw("REPAIR", "DENY", "URGENT", false)))
        assertEquals(PrivacyPolicy.EventKind.URGENT, PrivacyPolicy.classify(raw("REPAIR", "RESOLVED", "URGENT", false)))
        assertEquals(PrivacyPolicy.EventKind.URGENT, PrivacyPolicy.classify(raw("URGENT", "ALERT", "URGENT", true)))
        assertEquals(PrivacyPolicy.EventKind.URGENT, PrivacyPolicy.classify(raw("REPAIR", "ALERT", "NORMAL", true)))
        assertEquals(PrivacyPolicy.SUMMARY_URGENT, PrivacyPolicy.summaryFor(PrivacyPolicy.EventKind.URGENT))
    }

    @Test
    fun ordinaryClassificationAndFixedSummaryIgnoreModelText() {
        val kind = PrivacyPolicy.classify(raw("REPAIR", "OPEN", "NORMAL", true))
        assertEquals(PrivacyPolicy.EventKind.NORMAL_OPEN, kind)
        val summary = PrivacyPolicy.summaryFor(kind)
        assertEquals("家里可能需要修灯，方便时联系确认。", summary)
        assertFalse(summary.contains("旧鞋"))
        assertTrue(summary.contains("修灯"))

        assertEquals(PrivacyPolicy.EventKind.RESOLVED, PrivacyPolicy.classify(raw("REPAIR", "RESOLVED", "NORMAL", false)))
        assertEquals(PrivacyPolicy.EventKind.DENY, PrivacyPolicy.classify(raw("REPAIR", "DENY", "NORMAL", false)))
        assertEquals(PrivacyPolicy.EventKind.IGNORE, PrivacyPolicy.classify(raw("OTHER", "IGNORE", "NORMAL", false)))
        assertEquals(PrivacyPolicy.EventKind.IGNORE, PrivacyPolicy.classify(raw("REPAIR", "OPEN", "NORMAL", false)))
        assertEquals("", PrivacyPolicy.summaryFor(PrivacyPolicy.EventKind.DENY))
        assertEquals("", PrivacyPolicy.summaryFor(PrivacyPolicy.EventKind.IGNORE))
    }

    @Test
    fun factsComeOnlyFromCurrentEvent() {
        val kind = PrivacyPolicy.EventKind.NORMAL_OPEN
        assertEquals("客厅吊灯反复闪烁。请确认闪烁是否持续，商量何时安排检修。",
            PrivacyPolicy.summaryFor(kind, "客厅的吊灯一直闪，旧鞋磨脚别告诉孩子"))
        assertTrue(PrivacyPolicy.summaryFor(kind, "卧室灯不亮了，晚上看不清路").startsWith("卧室灯无法点亮。还提到看不清路"))
        assertEquals("", PrivacyPolicy.summaryFor(PrivacyPolicy.EventKind.DENY, "厨房灯坏了"))
        val gas = PrivacyPolicy.summaryFor(PrivacyPolicy.EventKind.URGENT, "厨房闻到燃气味，没有起火")
        assertEquals("厨房｜求助中提到闻到燃气味。请立即联系，确认是否已远离现场。", gas)
        assertEquals(PrivacyPolicy.SUMMARY_URGENT, EventSummary.urgent("如果摔倒了怎么办"))
        assertEquals(PrivacyPolicy.SUMMARY_URGENT, EventSummary.urgent("我没有摔倒"))
        assertTrue(EventSummary.urgent("我胸闷，喘不上气").contains("胸闷，呼吸困难"))
    }

    @Test
    fun normalOpenHeldForThreeSecondsThenDue() {
        val w = WindowPolicy()
        val held = w.add("e1", "REPAIR", 10_000L)
        assertEquals(13_000L, held.deadlineMs)
        assertEquals(13_000L, w.deadlineFor("e1"))
        assertTrue(w.due(12_999L).isEmpty())
        assertEquals(1, w.size())
        val due = w.due(13_000L)
        assertEquals(listOf("e1"), due.map { it.eventId })
        assertEquals(0, w.size())
        assertFalse(w.isPending("e1"))
    }

    @Test
    fun denyInWindowCancelsOnlyMatchingTopicAndNoSend() {
        val w = WindowPolicy()
        w.add("repair", "REPAIR", 1_000L)
        w.add("other", "OTHER", 1_000L)
        val cancelled = w.cancelTopic("REPAIR")
        assertEquals(listOf("repair"), cancelled.map { it.eventId })
        assertFalse(w.isPending("repair"))
        assertTrue(w.isPending("other"))
        assertEquals(listOf("other"), w.due(4_000L).map { it.eventId })
    }

    @Test
    fun targetSelectionNeverGuessesOrBatches() {
        val empty = TargetPolicy.selectSingle(emptyMap(), "REPAIR")
        assertNull(empty.reminderId)
        assertEquals(0, empty.count)

        val one = TargetPolicy.selectSingle(mapOf("r-1" to "REPAIR", "u-1" to "URGENT"), "REPAIR")
        assertEquals("r-1", one.reminderId)
        assertEquals(1, one.count)

        val two = TargetPolicy.selectSingle(mapOf("r-1" to "REPAIR", "r-2" to "REPAIR"), "REPAIR")
        assertNull(two.reminderId)
        assertEquals(2, two.count)
    }
}
