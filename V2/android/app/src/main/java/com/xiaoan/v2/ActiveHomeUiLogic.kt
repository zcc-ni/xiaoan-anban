package com.xiaoan.v2

/**
 * A50 主动服务入口（V3 ACTIVE）纯逻辑：所有 P0 未接入入口均不可操作，仅保留禁用语义与读屏说明；
 * 老人端“办事”页服务状态来自本机真实采集服务，不使用模拟通话或虚假状态。
 */
object ActiveHomeUiLogic {
    data class Entry(val id: String, val title: String, val subtitle: String = "", val notice: String = "暂未开放")

    val ELDER_HERO = Entry("elder_call", "打给小安", "应用内 AI 语音助手")
    val ELDER_SERVICES = listOf(
        Entry("elder_pick", "帮我选东西"),
        Entry("elder_who", "谁能帮我"),
        Entry("elder_recent", "最近办过的事")
    )
    val CHILD_DELEGATE = Entry("child_delegate", "请小安帮忙", "说说希望家人得到什么帮助")
    val CHILD_DECISIONS = listOf(
        Entry("child_shop", "帮家人看商品", "给出建议")
    )

    const val MIC_OFF = "麦克风未开启"
    const val CAPTURE_SOURCE = "手机麦克风"
    const val STOP_SCOPE_NOTE = "停止采集不表示取消已发出的事项。"
    const val DISABLED_DESC_SUFFIX = "，暂未开放，当前不可用"

    data class ServiceState(
        val running: Boolean,
        val stopping: Boolean,
        val title: String,
        val subtitle: String,
        val buttonLabel: String,
        val buttonEnabled: Boolean,
        val error: String = ""
    )

    fun entryDescription(e: Entry): String = e.title + DISABLED_DESC_SUFFIX

    /** 目前没有任何已接入的主动服务入口；可用列表为空，UI 不得为这些入口绑定点击/网络/权限行为。 */
    fun available(entries: List<Entry>): List<Entry> = entries.filter { it.notice.isBlank() }

    fun serviceState(running: Boolean, stopping: Boolean, stopError: String = ""): ServiceState {
        if (!running) {
            return ServiceState(
                running = false, stopping = false, title = MIC_OFF,
                subtitle = "当前没有采集；回到老人端会自动开启守护。",
                buttonLabel = "", buttonEnabled = false, error = ""
            )
        }
        val title = "正在采集 · 来源：$CAPTURE_SOURCE"
        return when {
            stopping -> ServiceState(
                running = true, stopping = true, title = title, subtitle = "正在停止，请稍候…",
                buttonLabel = "正在停止", buttonEnabled = false, error = ""
            )
            stopError.isNotBlank() -> ServiceState(
                running = true, stopping = false, title = title, subtitle = "停止未完成，请重试",
                buttonLabel = "重试停止", buttonEnabled = true, error = stopError
            )
            else -> ServiceState(
                running = true, stopping = false, title = title,
                subtitle = "只采集当前手机麦克风的声音。$STOP_SCOPE_NOTE",
                buttonLabel = "停止", buttonEnabled = true, error = ""
            )
        }
    }
}

