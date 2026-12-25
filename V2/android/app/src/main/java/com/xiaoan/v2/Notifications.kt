package com.xiaoan.v2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** 前台服务通知与普通/紧急提醒通知；提醒按 ID 独立通知、独立取消。 */
object Notifications {
    const val CH_SERVICE_ELDER = "xiaoan_elder_service"
    const val CH_SERVICE_CHILD = "xiaoan_child_service"
    const val CH_REMINDER_NORMAL = "xiaoan_reminder_normal"
    const val CH_REMINDER_URGENT = "xiaoan_reminder_urgent"
    const val ELDER_SERVICE_NOTIF_ID = 1001
    const val CHILD_SERVICE_NOTIF_ID = 1002
    const val REMINDER_TAG = "xiaoan_reminder"
    const val EXTRA_FOCUS_ITEM_ID = "focusItemId"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CH_SERVICE_ELDER, "小安守护服务", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_SERVICE_CHILD, "小安提醒接收服务", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_REMINDER_NORMAL, "提醒（普通）", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val urgent = NotificationChannel(
                CH_REMINDER_URGENT, "提醒（紧急）", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "安全求助紧急提醒：高优先级并震动"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 300, 500)
            }
            nm.createNotificationChannel(urgent)
        }
    }

    fun serviceNotification(
        ctx: Context,
        channel: String,
        title: String,
        text: String,
        activityClass: Class<*>
    ): Notification {
        ensureChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx,
            channel.hashCode(),
            Intent(ctx, activityClass).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, channel)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()
    }

    fun notificationIdFor(reminderId: String): Int = reminderId.hashCode()

    fun showReminder(ctx: Context, id: String, summary: String, priority: String, category: String) {
        ensureChannels(ctx)
        val urgent = priority.equals("URGENT", true) || category.equals("URGENT", true)
        val channel = if (urgent) CH_REMINDER_URGENT else CH_REMINDER_NORMAL
        val text = if (summary.isBlank()) "有一条新的提醒，请打开查看。" else summary
        val pi = PendingIntent.getActivity(
            ctx,
            notificationIdFor(id),
            Intent(ctx, ChildActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_FOCUS_ITEM_ID, id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(if (urgent) android.R.drawable.stat_notify_error else android.R.drawable.stat_notify_chat)
            .setContentTitle(if (urgent) "紧急提醒 · 安全求助" else "小安提醒")
            .setContentText(text)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (urgent) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(REMINDER_TAG, notificationIdFor(id), n)
        } catch (_: SecurityException) {
        }
    }

    fun cancelReminder(ctx: Context, id: String) {
        try {
            NotificationManagerCompat.from(ctx).cancel(REMINDER_TAG, notificationIdFor(id))
        } catch (_: SecurityException) {
        }
    }

    /** 角色切换/停止接收时清掉所有提醒通知；不清理前台服务通知。 */
    fun cancelAllReminders(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                for (sbn in nm.activeNotifications ?: emptyArray()) {
                    if (sbn.tag == REMINDER_TAG) {
                        nm.cancel(sbn.tag, sbn.id)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }
}
