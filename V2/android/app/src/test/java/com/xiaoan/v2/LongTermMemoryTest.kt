package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 长期记忆：从老人原话抽取个人事实、检索关键词（纯逻辑）。 */
class LongTermMemoryTest {
    @Test
    fun extractsNameFamilyAddressPreferenceAllergyAndMeds() {
        assertEquals(listOf("姓名" to "王秀兰"), LongTermMemory.extractFacts("我叫王秀兰"))
        assertEquals(listOf("女儿的名字" to "小丽"), LongTermMemory.extractFacts("我女儿叫小丽"))
        assertEquals(listOf("儿子的名字" to "大伟"), LongTermMemory.extractFacts("我儿子名叫大伟。"))
        assertEquals(listOf("住址" to "青岛市北区"), LongTermMemory.extractFacts("我住在青岛市北区"))
        assertEquals(listOf("喜好" to "吃饺子"), LongTermMemory.extractFacts("我喜欢吃饺子"))
        assertEquals(listOf("过敏" to "青霉素"), LongTermMemory.extractFacts("我对青霉素过敏"))
        assertEquals(listOf("健康状况" to "高血压"), LongTermMemory.extractFacts("我有高血压"))
        assertTrue(LongTermMemory.extractFacts("我每天吃降压药").any { it.first == "长期用药" })
    }

    @Test
    fun extractsMultipleFactsFromOneSentence() {
        val facts = LongTermMemory.extractFacts("我叫王秀兰，我女儿叫小丽，我对青霉素过敏")
        assertTrue(facts.contains("姓名" to "王秀兰"))
        assertTrue(facts.contains("女儿的名字" to "小丽"))
        assertTrue(facts.contains("过敏" to "青霉素"))
    }

    @Test
    fun leavesQuestionsWithoutPersonalFactsEmpty() {
        assertTrue(LongTermMemory.extractFacts("今天天气怎么样").isEmpty())
        assertTrue(LongTermMemory.extractFacts("二加二等于几").isEmpty())
        assertTrue(LongTermMemory.extractFacts("青岛今天冷不冷").isEmpty())
    }

    @Test
    fun keywordsCoverPronounsFamilyAndContentWords() {
        val k = LongTermMemory.keywordsOf("她叫什么名字")
        assertTrue(k.contains("她"))
        val k2 = LongTermMemory.keywordsOf("我女儿叫什么")
        assertTrue(k2.contains("女儿"))
        val k3 = LongTermMemory.keywordsOf("我上次说的那个药叫什么")
        assertTrue(k3.contains("那个"))
        assertTrue(k3.contains("上次"))
        assertFalse(k3.contains("什么"))
    }
}
