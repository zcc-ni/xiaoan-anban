package com.xiaoan.v2

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ModelConnectionTest {
    @Test fun missingFamilyCredentialsDoNotBlameTheModel() {
        val message = RealModeGate.summary(RealModeGate.Missing(listOf(RealModeGate.ELDER_TOKEN), false))
        assertTrue(message.contains("家庭后端"))
        assertFalse(message.contains("模型配置"))
    }

    @Test fun textAlternatives() {
        assertEquals("你好", Gpt.extractContent("""{"choices":[{"message":{"content":"你好"}}]}"""))
        assertEquals("你好", Gpt.extractContent("""{"choices":[{"message":{"content":[{"text":"你"},{"text":"好"}]}}]}"""))
    }

    @Test fun rejectsIncompleteAndEmptyResponses() {
        for (s in listOf("""{"choices":[{"finish_reason":"length","message":{"content":"一"}}]}""",
                """{"choices":[{"message":{"content":null,"audio":{"transcript":null}}}]}""")) {
            assertThrows(IOException::class.java) { Gpt.extractContent(s) }
        }
    }
}
