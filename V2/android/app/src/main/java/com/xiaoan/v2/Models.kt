package com.xiaoan.v2

data class TranscriptLine(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

/** 模型原始结构化字段；不包含 summary（模型自由文本一律不用于外发）。 */
data class RawAnalysis(
    val topic: String,
    val intent: String,
    val priority: String,
    val needReminder: Boolean
)
