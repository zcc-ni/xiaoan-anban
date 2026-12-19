package com.xiaoan.v2

/**
 * 本机配置（A-r2 起；A-r4 起强制真实模式，不再使用样例开关）。
 * - 老人端使用：serverBaseUrl / elderToken / GPT endpoint / model / apiKey
 * - 子女端只加载：serverBaseUrl / familyToken（子女路径不加载老人 Token 或模型密钥）
 * - gptMock 字段仅为旧调用兼容保留，始终为 false；配置/启动逻辑不得依赖样例模式。
 */
data class AppConfig(
    val serverBaseUrl: String,
    val elderToken: String,
    val familyToken: String,
    val gptEndpoint: String = "",
    val gptModel: String = "",
    val gptApiKey: String = "",
    val gptMock: Boolean = false
)
