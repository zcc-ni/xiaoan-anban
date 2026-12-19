package com.xiaoan.v2

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 按 AGENTS.md：本机每次守护会话独立保存为 UTF-8 Markdown，位于应用私有 files/conversations/；
 * 含完整转写/时间轴/结局，只留老人手机本机，不上传后端、不向子女同步。
 */
object ConversationStore {
    fun writeSession(context: Context, db: ElderDb, sessionId: String, active: Boolean): File? {
        val rows = db.sessionSegments(sessionId)
        val dir = File(context.filesDir, "conversations")
        if (!dir.exists()) dir.mkdirs()
        val date = rows.firstOrNull()?.startedAt?.take(10)
            ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val file = File(dir, "${date}_${sessionId}.md")
        val sb = StringBuilder()
        sb.append("# 小安本机语音记录\n\n")
        sb.append("- 会话 ID：").append(sessionId).append("\n")
        sb.append("- 状态：").append(if (active) "进行中" else "已结束").append("\n")
        sb.append("- 更新：").append(
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date())
        ).append("\n")
        sb.append("- 说明：仅保存在这台手机本机，不上传后端，不向子女端同步。\n\n")
        if (rows.isEmpty()) {
            sb.append("（本次会话暂无语音段）\n")
        }
        for (row in rows) {
            sb.append("## ").append(row.startedAt)
                .append(" · ").append(row.startMs).append("-").append(row.endMs).append("ms")
                .append(" · ").append(row.source).append("\n\n")
            sb.append("- 结局：`").append(row.outcome).append("`")
            if (row.note.isNotBlank()) sb.append(" — ").append(row.note)
            sb.append("\n")
            if (row.summary.isNotBlank()) sb.append("- 上报摘要（固定模板）：").append(row.summary).append("\n")
            sb.append("\n")
            if (row.lines.isEmpty()) {
                sb.append("（无可用转写）\n\n")
            } else {
                for (line in row.lines) {
                    sb.append("- `[${line.startMs}-${line.endMs}ms]` ").append(line.text).append("\n")
                }
                sb.append("\n")
            }
        }
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(sb.toString(), Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
        return file
    }
}
