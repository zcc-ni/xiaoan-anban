package com.xiaoan.v2

import org.junit.Assert.*
import org.junit.Test

class ChildInboxPresentationTest {
    private fun title(configured: Boolean = true, denied: Boolean = false,
                      failed: Boolean = false, loaded: Boolean = false) =
        ChildInboxPresentation.message(configured, denied, failed, loaded, InboxUiLogic.FILTER_ALL, 0).title

    @Test fun missingSettings() = assertEquals("尚未连接", title(configured = false))
    @Test fun loadingIsNotEmpty() = assertEquals("正在获取提醒…", title())
    @Test fun revokedAccessOverridesOldState() =
        assertEquals("暂无访问权限", title(denied = true, failed = true, loaded = true))
    @Test fun offlineCannotPromiseEmpty() =
        assertEquals("暂时无法获取提醒", title(failed = true, loaded = true))
    @Test fun loadedEmpty() = assertEquals("暂无需要处理的事", title(loaded = true))
    @Test fun labelPosition() {
        assertFalse(ChildInboxPresentation.stackLabel(393, 1f))
        assertTrue(ChildInboxPresentation.stackLabel(393, 1.3f))
        assertTrue(ChildInboxPresentation.stackLabel(320, 1f))
    }
}
