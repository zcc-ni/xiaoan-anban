package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** A30 子女端对账纯逻辑：不重复通知、按 ID 取消、摘要/优先级变化才更新通知。 */
class InboxReconcileTest {
    private fun item(
        id: String,
        summary: String = "家里可能需要修灯，方便时联系确认。",
        priority: String = "NORMAL",
        status: String = "OPEN",
        category: String = "REPAIR"
    ) = InboxItem(id, category, summary, status, "2026-12-19T00:00:00Z", priority)

    @Test
    fun firstSnapshotNotifiesAllActiveIds() {
        val items = listOf(item("r-1"), item("r-2"), item("r-3", priority = "URGENT", category = "URGENT"))
        val plan = InboxReconcile.plan(emptyMap(), items)
        assertEquals(listOf("r-1", "r-2", "r-3"), plan.notifyIds)
        assertTrue(plan.cancelIds.isEmpty())
    }

    @Test
    fun reconnectSameItemsDoesNotDuplicateNotifications() {
        val items = listOf(item("r-1"), item("r-2")).associateBy { it.id }
        val plan = InboxReconcile.plan(items, items.values.toList())
        assertTrue(plan.notifyIds.isEmpty())
        assertTrue(plan.cancelIds.isEmpty())
    }

    @Test
    fun followUpCancelsOnlyThatReminderId() {
        val old = listOf(item("r-1"), item("r-2"), item("r-3")).associateBy { it.id }
        val now = listOf(item("r-1", status = "FOLLOWED_UP"), item("r-2"), item("r-3"))
        val plan = InboxReconcile.plan(old, now)
        assertTrue(plan.notifyIds.isEmpty())
        assertEquals(listOf("r-1"), plan.cancelIds)
    }

    @Test
    fun removedRemindersCancelOnlyTheirIds() {
        val old = listOf(item("r-1"), item("r-2"), item("r-3")).associateBy { it.id }
        val now = listOf(item("r-2"))
        val plan = InboxReconcile.plan(old, now)
        assertTrue(plan.notifyIds.isEmpty())
        assertEquals(setOf("r-1", "r-3"), plan.cancelIds.toSet())
    }

    @Test
    fun replayOfIdenticalStateAndNewItemHandledSeparately() {
        val old = listOf(item("r-1")).associateBy { it.id }
        val now = listOf(item("r-1"), item("r-2"), item("r-u", priority = "URGENT", category = "URGENT"))
        val plan = InboxReconcile.plan(old, now)
        assertEquals(listOf("r-2", "r-u"), plan.notifyIds)
        assertTrue(plan.cancelIds.isEmpty())
    }

    @Test
    fun summaryOrPriorityChangeRefreshesSameIdNotification() {
        val old = listOf(item("r-1"), item("r-2")).associateBy { it.id }
        val now = listOf(
            item("r-1", summary = "家里可能需要修灯，方便时联系确认。"),
            item("r-2", priority = "URGENT", category = "URGENT")
        )
        val plan = InboxReconcile.plan(old, now)
        assertEquals(listOf("r-2"), plan.notifyIds)
        assertTrue(plan.cancelIds.isEmpty())
    }

    @Test
    fun websocketUrlMatchesContract() {
        val http = AppConfig(serverBaseUrl = "http://127.0.0.1:8000/", elderToken = "", familyToken = "f")
        val https = AppConfig(serverBaseUrl = "https://example.test", elderToken = "", familyToken = "f")
        assertEquals("ws://127.0.0.1:8000/api/v1/child/stream", Net.wsUrl(http))
        assertEquals("wss://example.test/api/v1/child/stream", Net.wsUrl(https))
        assertThrows(IllegalArgumentException::class.java) {
            Net.wsUrl(AppConfig(serverBaseUrl = "ftp://bad", elderToken = "", familyToken = "f"))
        }
    }
}
