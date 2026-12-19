package com.xiaoan.v2

/**
 * 子女端 I04 对账计划（纯逻辑，可单测）：
 * - 新增、摘要/优先级变化 → 通知；
 * - 仅在原状态非 FOLLOWED_UP 且新状态为 FOLLOWED_UP 时 → 按 ID 取消通知；
 * - 从 I04 活动列表移除 → 按 ID 取消通知；
 * - 其余（重放/重连返回同一提醒）→ 不重复通知。
 */
object InboxReconcile {
    data class Plan(val notifyIds: List<String>, val cancelIds: List<String>)

    fun plan(known: Map<String, InboxItem>, items: List<InboxItem>): Plan {
        val notify = ArrayList<String>()
        val cancel = LinkedHashSet<String>()
        val newIds = items.map { it.id }.toSet()
        for (it in items) {
            val old = known[it.id]
            if (old == null || old.summary != it.summary || old.priority != it.priority) {
                notify.add(it.id)
            } else if (old.status != it.status && it.status == "FOLLOWED_UP") {
                cancel.add(it.id)
            }
        }
        for (id in known.keys) {
            if (id !in newIds) cancel.add(id)
        }
        return Plan(notify, cancel.toList())
    }
}
