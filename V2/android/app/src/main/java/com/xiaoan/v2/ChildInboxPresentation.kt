package com.xiaoan.v2

/** 空列表不等于加载成功。仅在成功同步后显示业务空态。 */
internal object ChildInboxPresentation {
    fun stackLabel(widthDp: Int, fontScale: Float) = widthDp < 360 || fontScale >= 1.2f

    fun message(configured: Boolean, denied: Boolean, failed: Boolean, loaded: Boolean,
                filter: String, total: Int): InboxUiLogic.EmptyCopy = when {
        !configured -> InboxUiLogic.EmptyCopy("尚未连接", "完成接收设置后，就能查看家庭提醒。")
        denied -> InboxUiLogic.EmptyCopy("暂无访问权限", "请在接收设置中核对子女端信息。")
        failed -> InboxUiLogic.EmptyCopy("暂时无法获取提醒", "请检查连接后重试。")
        !loaded -> InboxUiLogic.EmptyCopy("正在获取提醒…", "请稍候。")
        total == 0 -> InboxUiLogic.EmptyCopy("暂无需要处理的事", "新提醒会显示在这里。")
        else -> InboxUiLogic.emptyCopy(filter, total)
    }
}
