package com.xiaoan.v2

import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*

/** 两端共享的原生设置布局。业务动作由页面提供。 */
internal object AnbanPanels {
    val paper = 0xFFF5F7F3.toInt()
    fun safe(root: View) {
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(b.left,b.top,b.right,b.bottom)
                i
            }
            root.requestApplyInsets()
        }
    }
    fun column(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun action(ctx: Context, label: String, click: () -> Unit) =
        Ui.primaryButton(ctx,label,Ui.WHITE,Ui.TEAL_DEEP,54,16f,false).apply {
            textSize = 17f
            Ui.margin(this,0,0,0,12,ctx)
            setOnClickListener { click() }
        }

    fun settings(ctx: Context, back: () -> Unit, fill: LinearLayout.() -> Unit): LinearLayout {
        val root = column(ctx)
        root.setBackgroundColor(paper)
        val bar = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx,12),Ui.dp(ctx,8),Ui.dp(ctx,18),Ui.dp(ctx,14))
            isFocusableInTouchMode = true
        }
        bar.addView(Ui.text(ctx,"‹",35f,Ui.TEAL_DEEP,gravity=Gravity.CENTER).apply {
            contentDescription = "返回首页"
            isFocusable = true
            background = Ui.ripple(Ui.rounded(Ui.WHITE,16f,context=ctx),0x220E6B5C)
            setOnClickListener { back() }
        }, LinearLayout.LayoutParams(Ui.dp(ctx,48),Ui.dp(ctx,48)))
        bar.addView(Ui.text(ctx,"设置",26f,Ui.INK,bold=true).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=Ui.dp(ctx,14) })
        root.addView(bar)
        val col = column(ctx).apply {
            setPadding(Ui.dp(ctx,18),0,Ui.dp(ctx,18),Ui.dp(ctx,24))
            fill()
        }
        root.addView(ScrollView(ctx).apply {
            isFillViewport=true
            addView(col,FrameLayout.LayoutParams(-1,-2))
        },LinearLayout.LayoutParams(-1,0,1f))
        return root
    }

    fun group(ctx: Context, title: String, icon: Int, body: View): LinearLayout {
        val panel = column(ctx).apply {
            background = null
            Ui.margin(this,0,0,0,14,ctx)
        }
        val row = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx,16),Ui.dp(ctx,14),Ui.dp(ctx,16),Ui.dp(ctx,14))
            minimumHeight=Ui.dp(ctx,64)
            isFocusable=true
            background = null
        }
        row.addView(Ui.icon(ctx,icon,21,Ui.TEAL,1.8f),LinearLayout.LayoutParams(Ui.dp(ctx,22),Ui.dp(ctx,22)))
        row.addView(Ui.text(ctx,title,19f,Ui.INK,true),LinearLayout.LayoutParams(0,-2,1f).apply{ marginStart=Ui.dp(ctx,10) })
        val arrow=Ui.text(ctx,"▾",21f,Ui.TEAL_DEEP,gravity=Gravity.CENTER)
        row.addView(arrow,LinearLayout.LayoutParams(Ui.dp(ctx,28),-2))
        panel.addView(row)
        panel.addView(body,LinearLayout.LayoutParams(-1,-2).apply { setMargins(0,0,0,0) })
        fun expanded(open:Boolean) {
            body.visibility=if(open) View.VISIBLE else View.GONE
            arrow.rotation=if(open) 0f else -90f
            row.contentDescription=title + if(open) "，已展开，点按收起" else "，已收起，点按展开"
        }
        expanded(true)
        row.setOnClickListener { expanded(body.visibility!=View.VISIBLE) }
        return panel
    }
}
