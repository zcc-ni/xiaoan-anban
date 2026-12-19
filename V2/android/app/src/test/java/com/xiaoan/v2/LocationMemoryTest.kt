package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 机主位置识别（长期记忆学习/当前问题城市）：纯逻辑。 */
class LocationMemoryTest {
    @Test
    fun detectsCityMentionedInQuestion() {
        assertEquals("青岛", LocationMemory.detectCity("今天青岛天气怎么样"))
        assertEquals("北京", LocationMemory.detectCity("我在北京"))
        assertEquals("烟台", LocationMemory.detectCity("烟台明天冷吗"))
        assertEquals("上海", LocationMemory.detectCity("上海浦东今天下雨吗"))
    }

    @Test
    fun leavesQuestionWithoutCityEmptySoCallerCanUseGpsOrMemory() {
        assertNull(LocationMemory.detectCity("今天天气怎么样"))
        assertNull(LocationMemory.detectCity("二加二等于几"))
        assertNull(LocationMemory.detectCity("   "))
    }

    @Test
    fun longerCityNamesWinOverShorterPrefixes() {
        // “吉林市”/“吉林”等都能命中；确保返回具体城市而不是其它更短片段
        assertEquals("乌鲁木齐", LocationMemory.detectCity("乌鲁木齐今天天气"))
        assertEquals("哈尔滨", LocationMemory.detectCity("哈尔滨冷不冷"))
    }
}
