package com.xiaoan.v2

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.Toast

/**
 * 角色入口（A-r4）：声波标识、双色标题、隐私简述与两张可整卡点击的角色卡。
 * 设置作为次入口，按角色隔离；本页不显示任何 Token、模型密钥或老人记录。
 * 返回本入口会停止当前角色服务并清掉提醒通知，避免残留采集与跨角色内容可见。
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.lightBars(this, 0xFFFCFAF5.toInt(), Ui.PAPER)
        val ctx = this
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Ui.SURFACE_2)
        }
        // 角色入口保持纯色背景，不展示品牌装饰。

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), Ui.dp(ctx, 10), Ui.dp(ctx, 22), Ui.dp(ctx, 14))
        }
        scroll.addView(
            col,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        frame.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        buildContent(col)
    }

    private fun buildContent(col: LinearLayout) {
        val ctx = this

        // 角色入口只保留两张角色卡。
        val brandRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val logo = FrameLayout(ctx).apply {
            background = Ui.gradient(
                intArrayOf(0xFF137C6B.toInt(), 0xFF0A4A41.toInt()), 11f,
                GradientDrawable.Orientation.TL_BR, context = ctx
            )
            elevation = Ui.dpFloat(ctx, 3f)
        }
        logo.addView(Ui.icon(ctx, Icons.WAVE, 22, Ui.WHITE, 2.2f), FrameLayout.LayoutParams(Ui.dp(ctx, 22), Ui.dp(ctx, 22), Gravity.CENTER))
        brandRow.addView(logo, LinearLayout.LayoutParams(Ui.dp(ctx, 34), Ui.dp(ctx, 34)))
        brandRow.addView(Ui.text(ctx, "小安 V2", 15.5f, Ui.INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = Ui.dp(ctx, 8) }
        })
        brandRow.addView(Space(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        brandRow.addView(Ui.pillLabel(ctx, "静默语音守护", 10.5f, Ui.TEAL_DEEP, 0x170E6B5C, padH = 10, padV = 5))
        brandRow.visibility = View.GONE
        val title = Ui.text(ctx, "", 1f, Ui.INK)
        title.visibility = View.GONE
        val lead = Ui.text(ctx, "", 1f, Ui.INK)
        lead.visibility = View.GONE
        val privacy = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 11), Ui.dp(ctx, 12), Ui.dp(ctx, 11))
            background = Ui.rounded(0xC7FFFDF8.toInt(), 15f, 0x260E6B5C, 1f, ctx)
        }
        val lock = Ui.icon(ctx, Icons.LOCK, 18, Ui.TEAL, 1.6f)
        privacy.addView(lock, LinearLayout.LayoutParams(Ui.dp(ctx, 18), Ui.dp(ctx, 18)).apply { topMargin = Ui.dp(ctx, 1); marginEnd = Ui.dp(ctx, 9) })
        val pcol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        pcol.addView(Ui.text(ctx, "完整对话只留在这台手机", 14.5f, Ui.TEAL_DEEP, bold = true))
        pcol.addView(Ui.text(ctx, "子女端只看摘要，不看全文。", 13.5f, 0xFF3D4C46.toInt()).apply {
            Ui.margin(this, 0, 2, 0, 0, ctx)
        })
        privacy.addView(pcol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        Ui.margin(privacy, 0, 16, 0, 14, ctx)
        privacy.visibility = View.GONE
        col.addView(buildElderCard())
        col.addView(Ui.spacer(ctx, 11))
        col.addView(buildChildCard())

        col.addView(Space(ctx), LinearLayout.LayoutParams(1, 0, 1f))

        // 移除底部说明与连接设置入口。
        val foot = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = Ui.dp(ctx, 48)
            Ui.margin(this, 0, 12, 0, 0, ctx)
        }
        val dot = View(ctx).apply { background = Ui.oval(Ui.TEAL, context = ctx) }
        foot.addView(dot, LinearLayout.LayoutParams(Ui.dp(ctx, 6), Ui.dp(ctx, 6)).apply { marginEnd = Ui.dp(ctx, 6) })
        foot.addView(Ui.text(ctx, "两台真实 Android 手机 · 同一 Wi-Fi 演示", 11.5f, 0xFF68756F.toInt(), lineSpacing = 1.3f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val settingsLink = Ui.text(ctx, "连接设置", 12.5f, Ui.TEAL_DEEP, bold = true).apply {
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            minimumHeight = Ui.dp(ctx, 48)
            setPadding(Ui.dp(ctx, 12), 0, 0, 0)
            contentDescription = "连接设置"
            setOnClickListener { showSettingsChooser() }
        }
        foot.addView(settingsLink, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        foot.visibility = View.GONE
        foot.visibility = View.GONE
    }

    private fun wrapWidth(tv: android.widget.TextView): android.widget.TextView {
        tv.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        return tv
    }

    private fun buildElderCard(): LinearLayout {
        val ctx = this
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 15), Ui.dp(ctx, 16), Ui.dp(ctx, 14))
            background = Ui.ripple(Ui.rounded(Ui.TEAL_DEEP, 22f, context = ctx), 0x33FFFFFF)
            isClickable = true
            isFocusable = true
            elevation = Ui.dpFloat(ctx, 6f)
            minimumHeight = Ui.dp(ctx, 152)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            contentDescription = "我是老人，进入老人端"
            setOnClickListener { enterRole(elder = true) }
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val orb = FrameLayout(ctx).apply { background = Ui.rounded(0x26FFFFFF, 13f, context = ctx) }
        orb.addView(Ui.icon(ctx, Icons.PERSON, 22, Ui.WHITE, 1.8f), FrameLayout.LayoutParams(Ui.dp(ctx, 22), Ui.dp(ctx, 22), Gravity.CENTER))
        top.addView(orb, LinearLayout.LayoutParams(Ui.dp(ctx, 40), Ui.dp(ctx, 40)))
        top.addView(Space(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(Ui.pillLabel(ctx, "老人使用", 11f, Ui.WHITE, 0x26FFFFFF, padH = 10, padV = 5))
        card.addView(top)
        card.addView(Ui.text(ctx, "我是老人", 26f, Ui.WHITE, bold = true).apply {
            Ui.margin(this, 0, 9, 0, 0, ctx)
        })
        card.addView(Ui.text(ctx, "进入老人端", 14.5f, 0xD1FFFFFF.toInt(), lineSpacing = 1.35f).apply {
            Ui.margin(this, 0, 5, 0, 0, ctx)
        })
        val cta = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            Ui.margin(this, 0, 9, 0, 0, ctx)
        }
        cta.addView(wrapWidth(Ui.text(ctx, "进入老人端", 14.5f, Ui.WHITE, bold = true)))
        cta.addView(wrapWidth(Ui.text(ctx, "→", 15.5f, Ui.WHITE, bold = true).apply {
            Ui.margin(this, 4, 0, 0, 0, ctx)
        }))
        card.addView(cta)
        return card
    }

    private fun buildChildCard(): LinearLayout {
        val ctx = this
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 15), Ui.dp(ctx, 16), Ui.dp(ctx, 14))
            background = Ui.ripple(Ui.rounded(Ui.SURFACE, 22f, Ui.LINE, 1f, ctx), 0x220E6B5C)
            isClickable = true
            isFocusable = true
            elevation = Ui.dpFloat(ctx, 3f)
            minimumHeight = Ui.dp(ctx, 152)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            contentDescription = "我是子女，进入子女端"
            setOnClickListener { enterRole(elder = false) }
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val orb = FrameLayout(ctx).apply { background = Ui.rounded(0x1A9A5B0A, 13f, context = ctx) }
        orb.addView(Ui.icon(ctx, Icons.BELL, 22, Ui.AMBER, 1.8f), FrameLayout.LayoutParams(Ui.dp(ctx, 22), Ui.dp(ctx, 22), Gravity.CENTER))
        top.addView(orb, LinearLayout.LayoutParams(Ui.dp(ctx, 40), Ui.dp(ctx, 40)))
        top.addView(Space(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(Ui.pillLabel(ctx, "家人使用", 11f, Ui.AMBER, 0x1A9A5B0A, padH = 10, padV = 5))
        card.addView(top)
        card.addView(Ui.text(ctx, "我是子女", 26f, Ui.INK, bold = true).apply {
            Ui.margin(this, 0, 9, 0, 0, ctx)
        })
        card.addView(Ui.text(ctx, "进入子女端", 14.5f, 0xFF5B6862.toInt(), lineSpacing = 1.35f).apply {
            Ui.margin(this, 0, 5, 0, 0, ctx)
        })
        val cta = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            Ui.margin(this, 0, 9, 0, 0, ctx)
        }
        cta.addView(wrapWidth(Ui.text(ctx, "进入子女端", 14.5f, Ui.TEAL_DEEP, bold = true)))
        cta.addView(wrapWidth(Ui.text(ctx, "→", 15.5f, Ui.TEAL_DEEP, bold = true).apply {
            Ui.margin(this, 4, 0, 0, 0, ctx)
        }))
        card.addView(cta)
        return card
    }

    private fun showSettingsChooser() {
        AlertDialog.Builder(this)
            .setTitle("连接设置")
            .setItems(arrayOf("老人端设置", "子女端设置")) { _, which ->
                if (which == 0) {
                    startActivity(
                        Intent(this, ElderActivity::class.java)
                            .putExtra(ElderActivity.EXTRA_TAB, ElderActivity.TAB_SETTINGS)
                    )
                } else {
                    SetupActivity.start(this, SetupActivity.ROLE_CHILD)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        // 回到角色入口：停止任何仍在运行的角色服务，并清理提醒通知，确保切换角色无残留。
        if (AppState.elderRunning || ElderService.running) {
            ElderService.requestStop(this)
        }
        if (AppState.childRunning || ChildService.running) {
            ChildService.requestStop(this)
        }
        Notifications.cancelAllReminders(this)
    }

    private fun enterRole(elder: Boolean) {
        // 配置缺失时仍允许进入角色页查看空态/说明；守护与接收启动前会明确提示缺少的配置或权限。
        if (elder) {
            startActivity(Intent(this, ElderActivity::class.java))
        } else {
            startActivity(Intent(this, ChildActivity::class.java))
        }
    }
}
