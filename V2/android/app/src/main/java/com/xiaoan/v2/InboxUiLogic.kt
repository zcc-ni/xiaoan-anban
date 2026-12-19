package com.xiaoan.v2

import java.util.Locale

/** 子女端列表的纯逻辑：三档筛选、紧急待办置顶、紧急跳转提示、空态文案与守护时长。 */
object InboxUiLogic {
    const val FOLLOW_UP_SCOPE_NOTE = "只标记你已跟进，不会关闭家人的事项。"
    const val NO_MORE_FIELDS_NOTE = "没有更多可显示的字段。"

    data class DetailField(val label: String, val value: String)

    /** A50：展开详情只展示接口已有字段，不编造商品/订单/联系人等不存在的信息。 */
    fun detailFields(item: InboxItem): List<DetailField> {
        val out = ArrayList<DetailField>()
        out.add(DetailField("类别", categoryLabel(item.category)))
        if (item.summary.isNotBlank()) out.add(DetailField("摘要", item.summary))
        if (item.createdAt.isNotBlank()) out.add(DetailField("时间", item.createdAt))
        if (item.status.isNotBlank()) out.add(DetailField("状态", statusLabel(item.status)))
        if (item.priority.isNotBlank()) out.add(DetailField("优先级", if (isUrgent(item)) "紧急" else "普通"))
        return out
    }

    /** 按 ID 展开/收起：同一时间只展开被点击的当前 ID；再次点击同一 ID 收起。 */
    fun toggleExpanded(currentId: String?, clickedId: String): String? =
        if (currentId == clickedId) null else clickedId

    /** 列表刷新/重排/筛选后，仅当展开项仍在当前可见列表时保留；避免选中项重排后串项。 */
    fun retainExpanded(currentId: String?, visible: List<InboxItem>): String? =
        currentId?.takeIf { id -> visible.any { it.id == id } }

    /** 紧急待处理提示需在任何筛选下都先于委托区显示。 */
    fun hasOpenUrgent(items: List<InboxItem>): Boolean = items.any { isUrgent(it) && it.status == "OPEN" }

    fun followUpActionLabel(pending: Boolean): String = if (pending) "提交中…" else "已跟进"

    const val FILTER_ALL = "all"
    const val FILTER_OPEN = "open"
    const val FILTER_FOLLOWED = "followed"

    data class EmptyCopy(val title: String, val desc: String)

    fun isUrgent(item: InboxItem): Boolean =
        item.priority.equals("URGENT", true) || item.category.equals("URGENT", true)

    fun sortOpenUrgentFirst(items: List<InboxItem>): List<InboxItem> =
        items.withIndex().sortedWith(
            compareBy({ if (isUrgent(it.value) && it.value.status == "OPEN") 0 else 1 }, { it.index })
        ).map { it.value }

    fun visible(items: List<InboxItem>, filter: String): List<InboxItem> {
        val filtered = when (filter) {
            FILTER_OPEN -> items.filter { it.status == "OPEN" }
            FILTER_FOLLOWED -> items.filter { it.status == "FOLLOWED_UP" }
            else -> items
        }
        return sortOpenUrgentFirst(filtered)
    }

    /** 其他筛选下存在紧急待跟进时，保留可见提示与跳转入口。 */
    fun shouldShowUrgentJump(filter: String, items: List<InboxItem>): Boolean =
        filter != FILTER_ALL && items.any { isUrgent(it) && it.status == "OPEN" }

    fun emptyCopy(filter: String, total: Int): EmptyCopy = when {
        filter == FILTER_OPEN && total > 0 ->
            EmptyCopy("待跟进的提醒都处理完了", "已跟进的提醒仍保留在“已跟进”里。")
        filter == FILTER_FOLLOWED && total > 0 ->
            EmptyCopy("还没有已跟进的提醒", "点击提醒卡片上的“已跟进”后会出现在这里。")
        filter == FILTER_FOLLOWED ->
            EmptyCopy("还没有已跟进的提醒", "有新情况时，小安会第一时间通知你。")
        else ->
            EmptyCopy("现在没有需要提醒的事", "有新情况时，小安会第一时间通知你。")
    }

    fun formatDuration(elapsedMs: Long): String {
        val s = (elapsedMs / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600L, (s % 3600L) / 60L, s % 60L)
    }

    fun categoryLabel(category: String): String = when (category.trim().uppercase(Locale.US)) {
        "REPAIR" -> "修灯"
        "URGENT" -> "安全求助"
        else -> "其他"
    }

    fun badgeLabel(item: InboxItem): String = when {
        isUrgent(item) -> "紧急 · 安全求助"
        item.category.equals("REPAIR", true) -> "修灯提醒"
        else -> "其他提醒"
    }

    fun statusLabel(status: String): String = if (status == "FOLLOWED_UP") "已跟进" else "待跟进"
}
