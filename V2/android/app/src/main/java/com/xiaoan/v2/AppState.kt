package com.xiaoan.v2

/** 进程内界面状态回显；不含原始音频、密钥日志或真实用户原文。 */
object AppState {
    // 老人端
    @Volatile
    var elderRunning: Boolean = false

    @Volatile
    var elderStatus: String = "已暂停"

    /** "sample" / "real" / "" */
    @Volatile
    var elderMode: String = ""

    @Volatile
    var lastError: String = ""

    @Volatile
    var elderLastReport: String = "尚未上报"

    @Volatile
    var elderLastReminderId: String = ""

    /** 本次守护开始的 elapsedRealtime；仅运行中由界面显示真实时长。 */
    @Volatile
    var elderStartedElapsed: Long = 0L

    // 子女端
    @Volatile
    var childRunning: Boolean = false

    @Volatile
    var childStatus: String = "已停止"

    @Volatile
    var childLastStatus: String = "尚未刷新"

    @Volatile
    var childWsConnected: Boolean = false

    @Volatile
    var childKnownCount: Int = 0

    @Volatile
    var childHasError: Boolean = false
}
