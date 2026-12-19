package com.xiaoan.v2

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * 首页内嵌“打给小安”语音助手期间的“守护接力”（老人无感）：
 * - 守护在后台运行时点击图标提问：先暂停守护（释放麦克风），记住原来的守护起点；
 * - 问小安结束（回答完成、失败、取消或离开老人端）时：用同一起点自动重启守护，计时连续；
 * - 老人不需要手动暂停或重新开始守护，首页也不显示采集状态或停止按钮。
 */
object GuardHandoff {
    const val EXTRA_RESUME_BASE_ELAPSED = "com.xiaoan.v2.extra.RESUME_BASE_ELAPSED"

    @Volatile
    private var resumeBaseElapsed: Long = 0L

    /** 已发起自动恢复、但守护服务尚未确认启动；用于界面避免闪一下“已暂停”。 */
    @Volatile
    private var resuming: Boolean = false

    val armed: Boolean
        get() = synchronized(this) { resumeBaseElapsed > 0L }

    val resumePending: Boolean
        get() = resuming

    /** 记录应在离开问小安后自动恢复的守护起点（elapsedRealtime 基准）。 */
    @Synchronized
    fun arm(baseElapsed: Long): Boolean {
        if (baseElapsed <= 0L) return false
        resumeBaseElapsed = baseElapsed
        resuming = false
        return true
    }

    @Synchronized
    fun disarm() {
        resumeBaseElapsed = 0L
        resuming = false
    }

    /** 是否需要在进入问小安时自动暂停守护。 */
    fun shouldPause(guardRunning: Boolean): Boolean = guardRunning && !armed

    /** 同一时刻只允许一个“离开问小安”的动作取走接力权。 */
    @Synchronized
    fun take(): Long {
        val base = resumeBaseElapsed
        resumeBaseElapsed = 0L
        if (base > 0L) resuming = true
        return base
    }

    /** 守护服务已真正接管（running=true）或已明确失败。 */
    fun onServiceStarted() {
        resuming = false
    }

    fun onResumeFailed() {
        resuming = false
    }

    fun resumeBase(intent: Intent?): Long =
        intent?.getLongExtra(EXTRA_RESUME_BASE_ELAPSED, 0L)?.coerceAtLeast(0L) ?: 0L

    /**
     * 离开问小安时调用：如果之前是从守护状态进入，这里自动重启守护。
     * 幂等：接力权被取走后再次调用不会重复启动。
     */
    fun resumeIfArmed(context: Context): Boolean {
        val base = take()
        if (base <= 0L) return false
        val app = context.applicationContext
        // 先恢复界面计时与运行态，避免返回守护页时闪一下“已暂停”；服务会用同一起点确认。
        AppState.elderStartedElapsed = base
        AppState.elderRunning = true
        AppState.elderStatus = "守护中"
        AppState.lastError = ""
        return try {
            ContextCompat.startForegroundService(
                app,
                Intent(app, ElderService::class.java)
                    .setAction(ElderService.ACTION_START)
                    .putExtra(EXTRA_RESUME_BASE_ELAPSED, base)
            )
            true
        } catch (e: Exception) {
            resuming = false
            AppState.elderRunning = false
            AppState.elderMode = ""
            AppState.elderStatus = "启动失败"
            AppState.lastError = "启动前台服务失败：${e.message?.take(80)}"
            false
        }
    }
}
