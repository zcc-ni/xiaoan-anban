package com.xiaoan.v2

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * 角色隔离的连接与模型设置页（独立次入口）：
 * - ROLE_ELDER：局域网地址、老人端 Token、GPT endpoint/model/key（真实模式固定开启，无样例开关）；
 * - ROLE_CHILD：只加载/显示服务端地址与子女端 Token，不接触老人 Token、GPT 配置或原文。
 * 凭据栏始终空白，不回显已保存 Token/API Key。
 */
class SetupActivity : Activity() {
    companion object {
        const val EXTRA_ROLE = "role"
        const val ROLE_ELDER = "elder"
        const val ROLE_CHILD = "child"
        fun start(context: Context, role: String) {
            context.startActivity(Intent(context, SetupActivity::class.java).putExtra(EXTRA_ROLE, role))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val role = intent.getStringExtra(EXTRA_ROLE) ?: ROLE_ELDER
        val elder = role == ROLE_ELDER
        val ctx = this
        val topColor = if (elder) 0xFFFBF8F1.toInt() else 0xFFF7FAF8.toInt()
        val bottomColor = if (elder) 0xFFF3ECDF.toInt() else 0xFFEFF4F2.toInt()
        Ui.lightBars(this, topColor, bottomColor)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.gradient(
                intArrayOf(topColor, bottomColor), 0f,
                GradientDrawable.Orientation.TOP_BOTTOM, context = ctx
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(Ui.dp(ctx, 22), Ui.dp(ctx, 6), Ui.dp(ctx, 22), Ui.dp(ctx, 10))
        }
        val hcol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hcol.addView(Ui.text(ctx, if (elder) "老人端 · 连接与模型" else "子女端 · 连接设置", 11.5f, Ui.TEAL, bold = true))
        hcol.addView(Ui.text(ctx, if (elder) "设置" else "连接设置", 28f, Ui.INK, bold = true, lineSpacing = 1.1f).apply {
            Ui.margin(this, 0, 3, 0, 0, ctx)
        })
        header.addView(hcol)
        header.addView(buildSwapButton())
        root.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), 0, Ui.dp(ctx, 22), Ui.dp(ctx, 24))
        }
        scroll.addView(
            content,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        if (elder) {
            val form = ElderSettingsForm(
                this,
                onSaved = { finish() },
                onSwitchRole = { returnToRoleGateway() }
            )
            content.addView(form.view)
        } else {
            val form = ChildSettingsForm(
                this,
                onSaved = { finish() },
                onBack = { returnToRoleGateway() }
            )
            content.addView(form.view)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    /** 返回角色入口：停止仍在运行的角色服务、清理通知，避免凭据/原文/采集残留。 */
    private fun returnToRoleGateway() {
        if (AppState.elderRunning || ElderService.running) ElderService.requestStop(this)
        if (AppState.childRunning || ChildService.running) ChildService.requestStop(this)
        Notifications.cancelAllReminders(this)
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        )
        finish()
    }

    private fun buildSwapButton(): FrameLayout {
        val ctx = this
        val btn = FrameLayout(ctx).apply {
            background = Ui.ripple(Ui.rounded(0xB8FFFDF8.toInt(), 13f, Ui.LINE, 1f, ctx), 0x220E6B5C)
            isClickable = true
            isFocusable = true
            contentDescription = "切换角色"
            setOnClickListener { returnToRoleGateway() }
        }
        btn.addView(Ui.icon(ctx, Icons.SWAP, 19, 0xFF45544E.toInt(), 1.7f), FrameLayout.LayoutParams(Ui.dp(ctx, 19), Ui.dp(ctx, 19), Gravity.CENTER))
        btn.layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 48), Ui.dp(ctx, 48))
        return btn
    }
}
