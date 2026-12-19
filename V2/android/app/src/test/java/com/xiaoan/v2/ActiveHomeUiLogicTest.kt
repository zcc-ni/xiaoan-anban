package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A50：主动服务入口禁用语义、真实采集状态映射、无可用入口断言。 */
class ActiveHomeUiLogicTest {
    @Test
    fun elderEntriesMatchDesignVocabularyAndAreAllUnavailable() {
        assertEquals("打给小安", ActiveHomeUiLogic.ELDER_HERO.title)
        assertEquals("应用内 AI 语音助手", ActiveHomeUiLogic.ELDER_HERO.subtitle)
        assertEquals(listOf("帮我选东西", "谁能帮我", "最近办过的事"), ActiveHomeUiLogic.ELDER_SERVICES.map { it.title })
        val all = listOf(ActiveHomeUiLogic.ELDER_HERO) + ActiveHomeUiLogic.ELDER_SERVICES
        assertTrue(all.all { it.notice == "暂未开放" })
        assertTrue(ActiveHomeUiLogic.available(all).isEmpty())
    }

    @Test
    fun childDelegateAndDecisionEntriesAreUnavailableAndUseV3Copy() {
        assertEquals("请小安帮忙", ActiveHomeUiLogic.CHILD_DELEGATE.title)
        assertEquals("说说希望家人得到什么帮助", ActiveHomeUiLogic.CHILD_DELEGATE.subtitle)
        assertEquals(listOf("帮家人看商品"), ActiveHomeUiLogic.CHILD_DECISIONS.map { it.title })
        assertTrue(ActiveHomeUiLogic.available(listOf(ActiveHomeUiLogic.CHILD_DELEGATE) + ActiveHomeUiLogic.CHILD_DECISIONS).isEmpty())
        assertTrue(ActiveHomeUiLogic.CHILD_DELEGATE.notice == "暂未开放")
        assertTrue(ActiveHomeUiLogic.CHILD_DECISIONS.all { it.notice == "暂未开放" })
    }

    @Test
    fun disabledDescriptionIsExplicitForScreenReaders() {
        assertEquals("打给小安，暂未开放，当前不可用", ActiveHomeUiLogic.entryDescription(ActiveHomeUiLogic.ELDER_HERO))
        assertEquals("帮我选东西，暂未开放，当前不可用", ActiveHomeUiLogic.entryDescription(ActiveHomeUiLogic.ELDER_SERVICES[0]))
        assertTrue(ActiveHomeUiLogic.entryDescription(ActiveHomeUiLogic.CHILD_DELEGATE).contains("暂未开放"))
        assertTrue(ActiveHomeUiLogic.STOP_SCOPE_NOTE.contains("不表示取消"))
    }

    @Test
    fun inactiveStateShowsMicOffAndNoFakeCallControls() {
        val s = ActiveHomeUiLogic.serviceState(running = false, stopping = false)
        assertEquals("麦克风未开启", s.title)
        assertFalse(s.running)
        assertFalse(s.buttonEnabled)
        assertFalse(s.stopping)
        assertEquals("", s.buttonLabel)
    }

    @Test
    fun runningStateShowsActualSourceAndStop() {
        val s = ActiveHomeUiLogic.serviceState(running = true, stopping = false)
        assertTrue(s.running)
        assertTrue(s.buttonEnabled)
        assertEquals("正在采集 · 来源：手机麦克风", s.title)
        assertEquals("停止", s.buttonLabel)
        assertTrue(s.subtitle.contains("不表示取消"))
    }

    @Test
    fun stoppingAndFailureStatesKeepSemanticsAndRetry() {
        val stopping = ActiveHomeUiLogic.serviceState(running = true, stopping = true)
        assertEquals("正在停止", stopping.buttonLabel)
        assertFalse(stopping.buttonEnabled)
        assertTrue(stopping.stopping)

        val failed = ActiveHomeUiLogic.serviceState(running = true, stopping = false, stopError = "停止未完成，请重试")
        assertEquals("重试停止", failed.buttonLabel)
        assertTrue(failed.buttonEnabled)
        assertTrue(failed.subtitle.contains("重试"))
        assertEquals("停止未完成，请重试", failed.error)
    }

    @Test
    fun allEntryIdsAreUniqueAndNoticeAlwaysPresent() {
        val all = listOf(ActiveHomeUiLogic.ELDER_HERO) + ActiveHomeUiLogic.ELDER_SERVICES +
            listOf(ActiveHomeUiLogic.CHILD_DELEGATE) + ActiveHomeUiLogic.CHILD_DECISIONS
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertTrue(all.all { it.notice == "暂未开放" })
    }
}

