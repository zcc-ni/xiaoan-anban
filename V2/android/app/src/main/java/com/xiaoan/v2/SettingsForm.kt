package com.xiaoan.v2

import android.app.Activity
import android.graphics.Paint
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

object SettingsUi {
    fun banner(activity: Activity, text: String): TextView =
        Ui.text(activity, text, 14f, 0xFF74521F.toInt(), lineSpacing = 1.45f).apply {
            setPadding(0, 0, 0, Ui.dp(activity, 12))
            background = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

    fun formCard(activity: Activity): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(activity, 13), Ui.dp(activity, 13), Ui.dp(activity, 13), Ui.dp(activity, 12))
            background = Ui.rounded(Ui.SURFACE, 17f, Ui.LINE, 1f, activity)
            elevation = Ui.dpFloat(activity, 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = Ui.dp(activity, 10) }
        }

    fun cardTitle(activity: Activity, text: String): TextView =
        Ui.text(activity, text, 15.5f, Ui.TEAL_DEEP, bold = true).apply {
            Ui.margin(this, 0, 0, 0, 8, activity)
        }

    fun field(activity: Activity, label: String, edit: EditText): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = Ui.dp(activity, 8) }
            addView(Ui.text(activity, label, 14f, 0xFF5E6B65.toInt()))
            edit.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(activity, 4) }
            addView(edit)
        }

    fun helper(activity: Activity, text: String): TextView =
        Ui.text(activity, text, 13f, 0xFF86918C.toInt(), lineSpacing = 1.45f)

    fun linkButton(activity: Activity, label: String): TextView =
        Ui.text(activity, label, 15.5f, Ui.TEAL_DEEP, bold = true, gravity = Gravity.CENTER).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            isClickable = true
            isFocusable = true
            minimumHeight = Ui.dp(activity, 48)
            gravity = Gravity.CENTER
            setPadding(Ui.dp(activity, 12), Ui.dp(activity, 12), Ui.dp(activity, 12), Ui.dp(activity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
}

/** 老人端连接与模型表单（老人端设置页与独立设置页共用）；凭据栏始终空白、不回显密钥；强制真实模式。 */
class ElderSettingsForm(
    private val activity: Activity,
    private val onSaved: (() -> Unit)? = null,
    private val onSwitchRole: (() -> Unit)? = null
) {
    private var saved: AppConfig = Config.loadElder(activity)
    private lateinit var serverEdit: EditText
    private lateinit var tokenEdit: EditText
    private lateinit var endpointEdit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var keyEdit: EditText
    val view: LinearLayout

    init {
        val ctx = activity
        view = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        view.addView(
            SettingsUi.banner(
                ctx,
                "请将手机和家庭后端连接到同一个局域网。\n" +
                    "守护在手机上识别语音，将转写文字发给模型分析；完整逐句记录只保存在这台手机。"
            )
        )

        val backend = SettingsUi.formCard(ctx).apply { background = null; elevation = 0f; setPadding(0, 0, 0, 0) }
        backend.addView(SettingsUi.cardTitle(ctx, "局域网后端"))
        serverEdit = Ui.edit(
            ctx, "http://127.0.0.1:8000", saved.serverBaseUrl,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply { contentDescription = "setupServer" }
        backend.addView(SettingsUi.field(ctx, "服务端地址", serverEdit))
        tokenEdit = Ui.edit(
            ctx, tokenHint(), "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ).apply { contentDescription = "setupElderToken" }
        backend.addView(SettingsUi.field(ctx, "老人端 Token", tokenEdit))
        backend.addView(SettingsUi.helper(ctx, "凭据只保存在这台手机，不在页面回显；留空保留已保存值。"))
        if (Config.demo) {
            backend.removeAllViews()
            backend.addView(SettingsUi.cardTitle(ctx, "双端测试 · 自动连接"))
            backend.addView(SettingsUi.helper(ctx, saved.serverBaseUrl))
        }
        view.addView(backend)

        val gpt = SettingsUi.formCard(ctx).apply { background = null; elevation = 0f; setPadding(0, 0, 0, 0) }
        gpt.addView(SettingsUi.cardTitle(ctx, "GPT 直连"))
        endpointEdit = Ui.edit(
            ctx, "https://…/v1/chat/completions", saved.gptEndpoint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply { contentDescription = "setupGptEndpoint" }
        gpt.addView(SettingsUi.field(ctx, "Endpoint", endpointEdit))

        val two = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = Ui.dp(ctx, 8) }
        }
        val modelCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        modelCol.addView(Ui.text(ctx, "模型 ID", 14f, 0xFF5E6B65.toInt()))
        modelEdit = Ui.edit(ctx, "模型 ID", saved.gptModel, InputType.TYPE_CLASS_TEXT).apply {
            textSize = 15f
            contentDescription = "setupGptModel"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(ctx, 4) }
        }
        modelCol.addView(modelEdit)
        val keyCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Ui.dp(ctx, 8)
            }
        }
        keyCol.addView(Ui.text(ctx, "API Key", 14f, 0xFF5E6B65.toInt()))
        keyEdit = Ui.edit(
            ctx, keyHint(), "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ).apply {
            textSize = 15f
            contentDescription = "setupGptApiKey"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(ctx, 4) }
        }
        keyCol.addView(keyEdit)
        two.addView(modelCol)
        two.addView(keyCol)
        gpt.addView(two)
        gpt.addView(SettingsUi.helper(ctx, "真实模式固定开启。API Key 只保存在这台手机，不回显、不写入日志。"))
        if (Config.fixedModel) {
            gpt.removeAllViews()
            gpt.addView(SettingsUi.cardTitle(ctx, "Custom · " + Config.CUSTOM_MODEL))
            gpt.addView(SettingsUi.helper(ctx, "专用演示包已内置密钥，请勿转发。开启守护后转写文字会发送至 " + Config.CUSTOM_ENDPOINT))
        }
        view.addView(gpt)

        val saveBtn = Ui.primaryButton(ctx, "保存设置", minHeightDp = 52).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = Ui.dp(ctx, 4) }
            setOnClickListener { save() }
        }
        if (!Config.demo) view.addView(saveBtn)
        val switchLink = SettingsUi.linkButton(ctx, "切换角色").apply {
            setOnClickListener { onSwitchRole?.invoke() }
        }
        view.addView(switchLink)
    }

    private fun tokenHint(): String =
        if (saved.elderToken.isNotBlank()) "已保存，留空保持不变" else "请输入老人端 Token"

    private fun keyHint(): String =
        if (saved.gptApiKey.isNotBlank()) "已保存，留空不变" else "请输入 API Key"

    fun save(): Boolean {
        if (Config.demo) return true
        val ctx = activity
        val server = serverEdit.text.toString().trim().trimEnd('/')
        try {
            Net.baseUrl(AppConfig(serverBaseUrl = server, elderToken = "", familyToken = ""))
        } catch (_: Exception) {
            Toast.makeText(ctx, "服务端地址需以 http:// 或 https:// 开头", Toast.LENGTH_LONG).show()
            return false
        }
        val tokenInput = tokenEdit.text.toString().trim()
        val token = if (tokenInput.isNotEmpty()) tokenInput else saved.elderToken
        if (token.isEmpty()) {
            Toast.makeText(ctx, "请填写老人端 Token", Toast.LENGTH_SHORT).show()
            return false
        }
        val endpoint = endpointEdit.text.toString().trim()
        val model = modelEdit.text.toString().trim()
        val keyInput = keyEdit.text.toString().trim()
        val key = if (keyInput.isNotEmpty()) keyInput else saved.gptApiKey
        if (endpoint.isEmpty() || !(endpoint.startsWith("http://") || endpoint.startsWith("https://"))) {
            Toast.makeText(ctx, "真实模式需填写完整的模型 Endpoint（http/https）", Toast.LENGTH_LONG).show()
            return false
        }
        if (model.isEmpty()) {
            Toast.makeText(ctx, "请填写模型 ID", Toast.LENGTH_SHORT).show()
            return false
        }
        if (key.isEmpty()) {
            Toast.makeText(ctx, "请填写模型 API Key", Toast.LENGTH_SHORT).show()
            return false
        }
        Config.saveElder(ctx, server, token, endpoint, model, key, false)
        saved = Config.loadElder(ctx)
        tokenEdit.setText("")
        keyEdit.setText("")
        tokenEdit.hint = tokenHint()
        keyEdit.hint = keyHint()
        Toast.makeText(ctx, "设置已保存到本机", Toast.LENGTH_SHORT).show()
        onSaved?.invoke()
        return true
    }
}

/** 子女端连接表单：只加载/保存服务端地址与子女端 Token，不加载老人 Token、GPT 配置或原文。 */
class ChildSettingsForm(
    private val activity: Activity,
    private val onSaved: (() -> Unit)? = null,
    private val onBack: (() -> Unit)? = null
) {
    private var saved: AppConfig = Config.loadChild(activity)
    private lateinit var serverEdit: EditText
    private lateinit var tokenEdit: EditText
    val view: LinearLayout

    init {
        val ctx = activity
        view = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        view.addView(SettingsUi.banner(ctx, "请将手机和家庭后端连接到同一个局域网。"))

        val card = SettingsUi.formCard(ctx)
        card.addView(SettingsUi.cardTitle(ctx, "局域网后端"))
        serverEdit = Ui.edit(
            ctx, "http://127.0.0.1:8000", saved.serverBaseUrl,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply { contentDescription = "setupServer" }
        card.addView(SettingsUi.field(ctx, "服务端地址", serverEdit))
        tokenEdit = Ui.edit(
            ctx,
            if (saved.familyToken.isNotBlank()) "已保存，留空保持不变" else "请输入子女端 Token",
            "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ).apply { contentDescription = "setupFamilyToken" }
        card.addView(SettingsUi.field(ctx, "子女端 Token", tokenEdit))
        card.addView(SettingsUi.helper(ctx, "只保存服务端地址与子女端 Token；凭据不在页面回显。"))
        if (Config.demo) {
            card.removeAllViews()
            card.addView(SettingsUi.cardTitle(ctx, "双端测试 · 自动连接"))
            card.addView(SettingsUi.helper(ctx, saved.serverBaseUrl))
        }
        view.addView(card)

        val saveBtn = Ui.primaryButton(ctx, "保存设置", minHeightDp = 52).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = Ui.dp(ctx, 4) }
            setOnClickListener { save() }
        }
        if (!Config.demo) view.addView(saveBtn)
        val backLink = SettingsUi.linkButton(ctx, "返回角色入口").apply {
            setOnClickListener { onBack?.invoke() }
        }
        view.addView(backLink)
    }

    fun save(): Boolean {
        if (Config.demo) return true
        val ctx = activity
        val server = serverEdit.text.toString().trim().trimEnd('/')
        try {
            Net.baseUrl(AppConfig(serverBaseUrl = server, elderToken = "", familyToken = ""))
        } catch (_: Exception) {
            Toast.makeText(ctx, "服务端地址需以 http:// 或 https:// 开头", Toast.LENGTH_LONG).show()
            return false
        }
        val tokenInput = tokenEdit.text.toString().trim()
        val token = if (tokenInput.isNotEmpty()) tokenInput else saved.familyToken
        if (token.isEmpty()) {
            Toast.makeText(ctx, "请填写子女端 Token", Toast.LENGTH_SHORT).show()
            return false
        }
        Config.saveChild(ctx, server, token)
        saved = Config.loadChild(ctx)
        tokenEdit.setText("")
        tokenEdit.hint = "已保存，留空保持不变"
        Toast.makeText(ctx, "配置已保存到本机", Toast.LENGTH_SHORT).show()
        onSaved?.invoke()
        return true
    }
}

