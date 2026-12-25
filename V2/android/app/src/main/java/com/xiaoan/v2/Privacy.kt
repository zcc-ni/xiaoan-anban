package com.xiaoan.v2

/** 缺少可信细节时使用的兜底摘要；任何模型 summary 文本都不进入外发请求。 */
object PrivacyPolicy {
    const val SUMMARY_REPAIR = "家里可能需要修灯，方便时联系确认。"
    const val SUMMARY_URGENT = "老人端检测到可能的安全求助，请立即联系确认。"
    const val WINDOW_MS = 3000L

    enum class EventKind { NORMAL_OPEN, RESOLVED, DENY, URGENT, IGNORE }

    /**
     * 安全优先：只要 topic=URGENT / intent=ALERT / priority=URGENT，即使模型同时给出
     * “别告诉/拒绝”也归为 URGENT（仍发安全提醒）。
     */
    fun classify(raw: RawAnalysis): EventKind {
        val topic = raw.topic.trim().uppercase()
        val intent = raw.intent.trim().uppercase()
        val priority = raw.priority.trim().uppercase()
        if (topic == "URGENT" || intent == "ALERT" || priority == "URGENT") {
            return EventKind.URGENT
        }
        if (topic == "REPAIR") {
            return when (intent) {
                "OPEN" -> if (raw.needReminder) EventKind.NORMAL_OPEN else EventKind.IGNORE
                "RESOLVED" -> EventKind.RESOLVED
                "DENY" -> EventKind.DENY
                else -> EventKind.IGNORE
            }
        }
        return EventKind.IGNORE
    }

    fun summaryFor(kind: EventKind, text: String = ""): String = when (kind) {
        EventKind.NORMAL_OPEN -> EventSummary.repair(text)
        EventKind.URGENT -> EventSummary.urgent(text)
        else -> ""
    }
}

/** 普通事件的本机待确认窗口（默认 3 秒）；紧急事件不经过窗口。 */
class WindowPolicy(val windowMs: Long = PrivacyPolicy.WINDOW_MS) {
    data class Held(val eventId: String, val topic: String, val deadlineMs: Long)

    private val pending = LinkedHashMap<String, Held>()

    fun add(eventId: String, topic: String, nowMs: Long): Held {
        val held = Held(eventId, topic, nowMs + windowMs)
        pending[eventId] = held
        return held
    }

    fun deadlineFor(eventId: String): Long? = pending[eventId]?.deadlineMs

    fun remove(eventId: String): Held? = pending.remove(eventId)

    fun isPending(eventId: String): Boolean = pending.containsKey(eventId)

    fun cancelTopic(topic: String): List<Held> {
        val removed = pending.values.filter { it.topic == topic }
        for (h in removed) pending.remove(h.eventId)
        return removed
    }

    fun due(nowMs: Long): List<Held> {
        val due = pending.values.filter { it.deadlineMs <= nowMs }
        for (h in due) pending.remove(h.eventId)
        return due
    }

    fun size(): Int = pending.size
}

/** 按目标 ID 选择唯一的活动普通提醒；0 条或多条都不得猜测/批量。 */
object TargetPolicy {
    data class Selection(val reminderId: String?, val count: Int)

    fun selectSingle(activeNormalByReminderId: Map<String, String>, topic: String): Selection {
        val ids = activeNormalByReminderId.filterValues { it == topic }.keys.toList()
        return Selection(if (ids.size == 1) ids[0] else null, ids.size)
    }
}
