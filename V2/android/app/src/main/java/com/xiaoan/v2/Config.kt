package com.xiaoan.v2

import android.content.Context
import android.content.SharedPreferences

/**
 * 本机配置（A-r4 起强制真实语音模式）：
 * - 新装与旧版升级都忽略旧 sampleMode/gptMock=true；不再提供样例开关；
 * - 老人端：服务端地址、老人端 Token、GPT endpoint/model/API key；子女端仅地址 + 子女端 Token；
 * - Token / API Key 默认留空，不在界面回显；专用调试包锁定 Custom，普通包手填凭据。
 */
object Config {
    val demo get() = BuildConfig.DEBUG && BuildConfig.DEMO_SERVER.isNotBlank()
    val fixedModel get() = BuildConfig.CUSTOM_KEY.isNotEmpty()
    const val CUSTOM_ENDPOINT = "https://api.openai-next.com/v1/chat/completions"
    const val CUSTOM_MODEL = "gpt-6.3-astra"
    private const val PREFS = "xiaoan_v2_prefs"
    const val DEFAULT_SERVER = "http://127.0.0.1:8000"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): AppConfig {
        val p = prefs(context)
        // LIVE.md：旧配置 sampleMode/gptMock=true 也强制迁移为真实模式。
        if (p.getBoolean("gptMock", false)) {
            p.edit().putBoolean("gptMock", false).apply()
        }
        return AppConfig(
            serverBaseUrl = if (demo) BuildConfig.DEMO_SERVER else p.getString("serverBaseUrl", DEFAULT_SERVER)!!,
            elderToken = if (demo) BuildConfig.DEMO_ELDER else p.getString("elderToken", "")!!,
            familyToken = if (demo) BuildConfig.DEMO_FAMILY else p.getString("familyToken", "")!!,
            gptEndpoint = if (fixedModel) CUSTOM_ENDPOINT else p.getString("gptEndpoint", CUSTOM_ENDPOINT)!!,
            gptModel = if (fixedModel) CUSTOM_MODEL else p.getString("gptModel", CUSTOM_MODEL)!!,
            gptApiKey = if (fixedModel) BuildConfig.CUSTOM_KEY else p.getString("gptApiKey", "")!!,
            gptMock = false
        )
    }

    /** 老人端路径只读取老人侧字段；不向老人 UI/服务暴露子女端 Token。 */
    fun loadElder(context: Context): AppConfig = load(context).copy(familyToken = "", gptMock = false)

    /** 子女端路径不加载老人 Token、GPT endpoint/model/key；避免子女界面/服务接触老人凭据。 */
    fun loadChild(context: Context): AppConfig {
        val p = prefs(context)
        return AppConfig(
            serverBaseUrl = if (demo) BuildConfig.DEMO_SERVER else p.getString("serverBaseUrl", DEFAULT_SERVER)!!,
            elderToken = "",
            familyToken = if (demo) BuildConfig.DEMO_FAMILY else p.getString("familyToken", "")!!,
            gptEndpoint = "",
            gptModel = "",
            gptApiKey = "",
            gptMock = false
        )
    }

    fun saveElder(
        context: Context,
        serverBaseUrl: String,
        elderToken: String,
        gptEndpoint: String,
        gptModel: String,
        gptApiKey: String,
        @Suppress("UNUSED_PARAMETER") sampleModeIgnored: Boolean = false
    ) {
        if (demo) return
        prefs(context).edit()
            .putString("serverBaseUrl", serverBaseUrl.trim().trimEnd('/'))
            .putString("elderToken", elderToken.trim())
            .apply { if (!fixedModel) putString("gptEndpoint", gptEndpoint.trim())
            .putString("gptModel", gptModel.trim())
            .putString("gptApiKey", gptApiKey.trim()) }
            .putBoolean("gptMock", false)
            .apply()
    }

    fun saveChild(context: Context, serverBaseUrl: String, familyToken: String) {
        if (demo) return
        prefs(context).edit()
            .putString("serverBaseUrl", serverBaseUrl.trim().trimEnd('/'))
            .putString("familyToken", familyToken.trim())
            .apply()
    }

    /** 兼容旧调用；A-r4 起强制真实模式。 */
    fun save(context: Context, config: AppConfig) {
        if (demo) return
        prefs(context).edit()
            .putString("serverBaseUrl", config.serverBaseUrl.trim().trimEnd('/'))
            .putString("elderToken", config.elderToken.trim())
            .putString("familyToken", config.familyToken.trim())
            .apply { if (!fixedModel) putString("gptEndpoint", config.gptEndpoint.trim())
            .putString("gptModel", config.gptModel.trim())
            .putString("gptApiKey", config.gptApiKey.trim()) }
            .putBoolean("gptMock", false)
            .apply()
    }
}

