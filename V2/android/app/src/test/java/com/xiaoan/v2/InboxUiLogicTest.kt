package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxUiLogicTest {
    private fun item(
        id: String,
        category: String = "REPAIR",
        status: String = "OPEN",
        priority: String = "NORMAL",
        summary: String = "s-$id"
    ) = InboxItem(id, category, summary, status, "2026-12-19T01:00:00Z", priority)

    @Test fun allFilterKeepsEveryStatus() {
        val items = listOf(item("a"), item("b", status = "FOLLOWED_UP"))
        assertEquals(listOf("a", "b"), InboxUiLogic.visible(items, InboxUiLogic.FILTER_ALL).map { it.id })
    }

    @Test fun openFilterShowsOnlyOpen() {
        val items = listOf(item("a"), item("b", status = "FOLLOWED_UP"), item("c"))
        assertEquals(listOf("a", "c"), InboxUiLogic.visible(items, InboxUiLogic.FILTER_OPEN).map { it.id })
    }

    @Test fun followedFilterShowsOnlyFollowedUp() {
        val items = listOf(item("a"), item("b", status = "FOLLOWED_UP"))
        assertEquals(listOf("b"), InboxUiLogic.visible(items, InboxUiLogic.FILTER_FOLLOWED).map { it.id })
    }

    @Test fun openUrgentIsPinnedFirst() {
        val items = listOf(
            item("normal-1"),
            item("urgent-followed", category = "URGENT", priority = "URGENT", status = "FOLLOWED_UP"),
            item("normal-2"),
            item("urgent-open", category = "URGENT", priority = "URGENT")
        )
        val sorted = InboxUiLogic.visible(items, InboxUiLogic.FILTER_ALL).map { it.id }
        assertEquals(listOf("urgent-open", "normal-1", "urgent-followed", "normal-2"), sorted)
    }

    @Test fun pinnedOrderIsStableAmongMultipleUrgentOpen() {
        val items = listOf(item("u1", category = "URGENT", priority = "URGENT"), item("n1"), item("u2", category = "URGENT", priority = "URGENT"))
        assertEquals(listOf("u1", "u2", "n1"), InboxUiLogic.visible(items, InboxUiLogic.FILTER_ALL).map { it.id })
    }

    @Test fun urgentJumpOnlyUnderOtherFiltersWithOpenUrgent() {
        val urgentOpen = listOf(item("u", category = "URGENT", priority = "URGENT"))
        assertFalse(InboxUiLogic.shouldShowUrgentJump(InboxUiLogic.FILTER_ALL, urgentOpen))
        assertTrue(InboxUiLogic.shouldShowUrgentJump(InboxUiLogic.FILTER_FOLLOWED, urgentOpen))
        assertTrue(InboxUiLogic.shouldShowUrgentJump(InboxUiLogic.FILTER_OPEN, urgentOpen))
        val urgentDone = listOf(item("u", category = "URGENT", priority = "URGENT", status = "FOLLOWED_UP"))
        assertFalse(InboxUiLogic.shouldShowUrgentJump(InboxUiLogic.FILTER_FOLLOWED, urgentDone))
        assertFalse(InboxUiLogic.shouldShowUrgentJump(InboxUiLogic.FILTER_OPEN, listOf(item("n"))))
    }

    @Test fun emptyCopyDistinguishesNoDataAndFilterEmpty() {
        assertEquals("现在没有需要提醒的事", InboxUiLogic.emptyCopy(InboxUiLogic.FILTER_ALL, 0).title)
        assertEquals("现在没有需要提醒的事", InboxUiLogic.emptyCopy(InboxUiLogic.FILTER_OPEN, 0).title)
        assertEquals("待跟进的提醒都处理完了", InboxUiLogic.emptyCopy(InboxUiLogic.FILTER_OPEN, 2).title)
        assertEquals("已跟进的提醒仍保留在“已跟进”里。", InboxUiLogic.emptyCopy(InboxUiLogic.FILTER_OPEN, 2).desc)
        assertEquals("还没有已跟进的提醒", InboxUiLogic.emptyCopy(InboxUiLogic.FILTER_FOLLOWED, 2).title)
        assertEquals("点击提醒卡片上的“已跟进”后会出现在这里。", InboxUiLogic.emptyCopy(InboxUiLogic.FILTER_FOLLOWED, 2).desc)
        assertEquals("有新情况时，小安会第一时间通知你。", InboxUiLogic.emptyCopy(InboxUiLogic.FILTER_FOLLOWED, 0).desc)
    }

    @Test fun durationFormatsAsHoursMinutesSeconds() {
        assertEquals("00:00:00", InboxUiLogic.formatDuration(0))
        assertEquals("00:00:59", InboxUiLogic.formatDuration(59_900))
        assertEquals("00:02:14", InboxUiLogic.formatDuration(134_000))
        assertEquals("02:14:08", InboxUiLogic.formatDuration(8_048_000))
        assertEquals("00:00:00", InboxUiLogic.formatDuration(-5_000))
    }

    @Test fun labelsMatchPrototypeVocabulary() {
        val repair = item("r")
        val urgent = item("u", category = "URGENT", priority = "URGENT")
        val other = item("o", category = "OTHER")
        assertEquals("修灯提醒", InboxUiLogic.badgeLabel(repair))
        assertEquals("紧急 · 安全求助", InboxUiLogic.badgeLabel(urgent))
        assertEquals("其他提醒", InboxUiLogic.badgeLabel(other))
        assertEquals("修灯", InboxUiLogic.categoryLabel("REPAIR"))
        assertEquals("安全求助", InboxUiLogic.categoryLabel("URGENT"))
        assertEquals("其他", InboxUiLogic.categoryLabel("OTHER"))
        assertEquals("待跟进", InboxUiLogic.statusLabel("OPEN"))
        assertEquals("已跟进", InboxUiLogic.statusLabel("FOLLOWED_UP"))
    }

    @Test fun expandIsByIdAndResetsOnlyWhenSameIdClicked() {
        assertEquals("a", InboxUiLogic.toggleExpanded(null, "a"))
        assertEquals("b", InboxUiLogic.toggleExpanded("a", "b"))
        assertEquals(null, InboxUiLogic.toggleExpanded("b", "b"))
    }

    @Test fun expandedIdSurvivesRefreshReorderButNotRemoval() {
        val a = item("a")
        val b = item("b")
        assertEquals("a", InboxUiLogic.retainExpanded("a", listOf(b, a)))
        assertEquals(null, InboxUiLogic.retainExpanded("a", listOf(b)))
        assertEquals(null, InboxUiLogic.retainExpanded(null, listOf(a)))
    }

    @Test fun expandedDetailsUseOnlyAllowedFieldsAndNeverInventMissingOnes() {
        val full = InboxUiLogic.detailFields(item("u", category = "URGENT", priority = "URGENT", summary = "安全求助摘要"))
        assertEquals(listOf("类别", "摘要", "时间", "状态", "优先级"), full.map { it.label })
        assertTrue(full.any { it.label == "优先级" && it.value == "紧急" })
        val blankSummary = InboxUiLogic.detailFields(item("n", summary = ""))
        assertFalse(blankSummary.any { it.label == "摘要" })
        assertTrue(blankSummary.none { it.label.contains("商品") || it.label.contains("订单") || it.label.contains("联系人") })
    }

    @Test fun urgentTopHintShowsWheneverAnyOpenUrgentExistsRegardlessOfFilter() {
        val openUrgent = item("u", category = "URGENT", priority = "URGENT")
        val followedUrgent = item("f", category = "URGENT", priority = "URGENT", status = "FOLLOWED_UP")
        assertTrue(InboxUiLogic.hasOpenUrgent(listOf(item("n"), openUrgent)))
        assertFalse(InboxUiLogic.hasOpenUrgent(listOf(followedUrgent, item("n"))))
        assertEquals("只标记你已跟进，不会关闭家人的事项。", InboxUiLogic.FOLLOW_UP_SCOPE_NOTE)
        assertEquals("没有更多可显示的字段。", InboxUiLogic.NO_MORE_FIELDS_NOTE)
    }
}
