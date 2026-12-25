package com.xiaoan.v2

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 老人端（A-r17，真实模式）：
 * - 进入老人端自动开启守护；首页不显示“正在采集”状态条，也不提供停止按钮；
 * - 首页“打给小安”为内嵌语音助手：点一下直接在本页录音（自动暂停守护）→ 本机 Vosk 转写 →
 *   模型回答；危险问题推送给子女端；结束后自动恢复守护，全程不跳转页面；
 * - 记录页：本机完整逐句时间轴与事件标签；设置页：连接、模型与守护/记录管理（凭据不回显）；
 * - 内部切页不停止服务；返回角色入口/切换角色会停止服务并清理通知。
 */
class ElderActivity : Activity() {
    companion object {
        private const val REQ_MIC = 201
        const val EXTRA_TAB = "tab"
        const val TAB_GUARD = 0
        const val TAB_TIMELINE = 1
        const val TAB_SETTINGS = 2
        const val TAB_ACTIVE = 3
    }

    private lateinit var db: ElderDb
    private lateinit var headerContainer: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var settingsFab: TextView
    private lateinit var homePage: ScrollView
    private lateinit var timelinePage: ScrollView
    private lateinit var activePage: LinearLayout
    private val pages = arrayOfNulls<View>(4)
    private var activeTab = TAB_GUARD
    private var homeTitle: TextView? = null

    private lateinit var managementPage: ScrollView
    private lateinit var guardCard: LinearLayout
    private lateinit var guardPill: LinearLayout
    private lateinit var guardPulse: View
    private lateinit var guardPillText: TextView
    private lateinit var guardTime: TextView
    private lateinit var micOrb: FrameLayout
    private lateinit var micRing: View
    private lateinit var micInner: FrameLayout
    private lateinit var micIcon: UiIcon
    private lateinit var guardTitle: TextView
    private lateinit var guardDesc: TextView
    private lateinit var guardNoteIcon: UiIcon
    private lateinit var guardNoteText: TextView
    private lateinit var toggleBtn: TextView
    private lateinit var serviceChipText: TextView
    private lateinit var warningBox: LinearLayout
    private lateinit var warningIcon: UiIcon
    private lateinit var warningText: TextView
    private lateinit var recentContainer: LinearLayout

    private lateinit var timelineList: LinearLayout
    private lateinit var timelineCount: TextView
    private lateinit var settingsForm: ElderSettingsForm

    private var recentSig: String = "\u0000"
    private var lastTimelineSig = ""
    private var lastDynSig = ""
    private var lastActiveSig = ""
    private var guardVisualReady = false
    private var lastGuardOn: Boolean? = null
    private var pendingStart = false
    private var autoStartTried = false

    // 首页内嵌“问小安”语音助手状态：点击图标直接在本页录音，不跳转页面。
    private enum class AskState { IDLE, PAUSING, LISTENING, TRANSCRIBING, THINKING, SPEAKING, OPERATING, DONE, ERROR }
    private lateinit var heroCard: LinearLayout
    private lateinit var heroTitle: TextView
    private lateinit var heroSubtitle: TextView
    private lateinit var heroNote: TextView
    private lateinit var askPanel: LinearLayout
    private lateinit var askHeard: TextView
    private lateinit var askAnswer: TextView
    private lateinit var askNotice: TextView
    private lateinit var askOpStatus: TextView
    private lateinit var askAccessBtn: TextView
    private lateinit var askExitBtn: TextView
    @Volatile private var askState = AskState.IDLE
    private var askSeq = 0
    @Volatile private var askRecording = false
    @Volatile private var askCancelled = false
    @Volatile private var askHeardText = ""
    @Volatile private var askAnswerText = ""
    @Volatile private var askNoticeText = ""
    @Volatile private var askErrorText = ""
    @Volatile private var askOpText = ""
    @Volatile private var askOpNeedAccess = false
    @Volatile private var askFamilySent = false
    private var lastAskSig = ""
    // 小安语音回答（系统 TTS）：回答只说不用文字展示；守护等小安说完再恢复。
    private var voice: VoiceSpeaker? = null
    @Volatile private var speakLatch: CountDownLatch? = null
    @Volatile private var speakOutcome: String = ""
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            // 仅刷新当前可见页，避免在设置页/记录页产生无意义的重绘，也减少真机 UI 自动化被持续刷新干扰。
            if (activeTab == TAB_GUARD || activeTab == TAB_SETTINGS) refreshDynamicUi()
            if (activeTab == TAB_TIMELINE || activeTab == TAB_SETTINGS) refreshTimeline(force = false)
            if (activeTab == TAB_ACTIVE) refreshActivePageUi()
            mainHandler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = ElderDb(this)
        voice = VoiceSpeaker(this)
        Ui.lightBars(this, 0xFFFBF8F1.toInt(), 0xFFF3ECDF.toInt())
        val ctx = this
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.gradient(
                intArrayOf(0xFFFBF8F1.toInt(), 0xFFF3ECDF.toInt()), 0f,
                GradientDrawable.Orientation.TOP_BOTTOM, context = ctx
            )
        }
        headerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), Ui.dp(ctx, 4), Ui.dp(ctx, 22), Ui.dp(ctx, 10))
        }
        root.addView(headerContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        contentContainer = FrameLayout(this)
        root.addView(contentContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        tabBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        setContentView(root)
                settingsFab = Ui.text(this, "⚙", 22f, Ui.TEAL_DEEP, bold = true, gravity = Gravity.CENTER).apply {
            background = Ui.ripple(Ui.rounded(Ui.WHITE, 999f, Ui.LINE, 1f, this@ElderActivity), 0x220E6B5C)
            elevation = Ui.dpFloat(this@ElderActivity, 8f)
            isClickable = true
            isFocusable = true
            contentDescription = "打开管理"
            setOnClickListener { openManagement() }
        }
        homePage = buildHomePage()
        timelinePage = buildTimelinePage()
        activePage = buildActivePage()
        settingsForm = ElderSettingsForm(
            this,
            onSaved = {
                if (!isRunning()) AppState.lastError = ""
                lastDynSig = ""
                refreshDynamicUi()
                refreshTimeline(force = true)
            },
            onSwitchRole = { switchRole() }
        )
        managementPage = buildManagementPage()
        pages[TAB_GUARD] = homePage
        pages[TAB_TIMELINE] = timelinePage
        pages[TAB_SETTINGS] = managementPage
        pages[TAB_ACTIVE] = activePage
        val initialTab = intent.getIntExtra(EXTRA_TAB, TAB_ACTIVE)
        selectTab(if (initialTab in 0..3) initialTab else TAB_ACTIVE)
    }

    private fun selectTab(index: Int) {
        // 离开“小安”首页时，如果正在问小安，取消本轮并自动恢复守护。
        if (activeTab == TAB_ACTIVE && index != TAB_ACTIVE && ::heroCard.isInitialized) cancelAskAndResume()
        activeTab = index
        contentContainer.removeAllViews()
        val page = pages[index] ?: return
        contentContainer.addView(
            page,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        if (::settingsFab.isInitialized && index == TAB_SETTINGS) {
            contentContainer.addView(settingsFab, FrameLayout.LayoutParams(Ui.dp(this, 54), Ui.dp(this, 54), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = Ui.dp(this@ElderActivity, 18)
                bottomMargin = Ui.dp(this@ElderActivity, 18)
            })
        }
        buildHeader()
        buildTabBar()
        guardCard.visibility = if (index == TAB_GUARD) View.VISIBLE else View.GONE
        if (index == TAB_TIMELINE || index == TAB_SETTINGS) refreshTimeline(force = true)
        if (index == TAB_GUARD) {
            lastDynSig = ""
            refreshDynamicUi()
        }
        if (index == TAB_ACTIVE) {
            lastActiveSig = ""
            refreshActivePageUi()
        }
    }

    private fun buildTabBar() {
        tabBar.removeAllViews()
        val ctx = this
        val items = listOf(Triple("小安", Icons.PHONE, TAB_ACTIVE))
        for ((label, icon, idx) in items) {
            val active = idx == activeTab
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = Ui.dp(ctx, 56)
                setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 6), Ui.dp(ctx, 4), Ui.dp(ctx, 5))
                background = if (active) Ui.rounded(0x160E6B5C, 14f, context = ctx) else null
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { selectTab(idx) }
            }
            item.addView(
                Ui.icon(ctx, icon, 22, if (active) Ui.TEAL_DEEP else Ui.MUTED_2, 1.8f),
                LinearLayout.LayoutParams(Ui.dp(ctx, 22), Ui.dp(ctx, 22)).apply { gravity = Gravity.CENTER_HORIZONTAL }
            )
            item.addView(Ui.text(ctx, label, 14f, if (active) Ui.TEAL_DEEP else Ui.MUTED_2, bold = true, gravity = Gravity.CENTER).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = Ui.dp(ctx, 3) }
            })
            tabBar.addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Ui.dp(ctx, 4)
                marginEnd = Ui.dp(ctx, 4)
            })
        }
        tabBar.visibility = View.GONE
    }

    private fun openManagement() {
        if (activeTab == TAB_ACTIVE && ::heroCard.isInitialized) cancelAskAndResume()
        activeTab = TAB_SETTINGS
        contentContainer.removeAllViews()
        contentContainer.addView(managementPage, FrameLayout.LayoutParams(-1, -1))
        buildHeader()
        buildTabBar()
        managementPage.post { managementPage.fullScroll(View.FOCUS_DOWN) }
    }

    private fun buildManagementPage(): ScrollView {
        val ctx = this
        val scroll = ScrollView(ctx).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), Ui.dp(ctx, 10), Ui.dp(ctx, 22), Ui.dp(ctx, 28))
        }
        col.addView(Ui.text(ctx, "管理", 28f, Ui.INK, bold = true))
        col.addView(Ui.text(ctx, "守护管理", 19f, Ui.INK, bold = true).apply { Ui.margin(this, 0, 16, 0, 4, ctx) })
        (guardCard.parent as? ViewGroup)?.removeView(guardCard)
        (toggleBtn.parent as? ViewGroup)?.removeView(toggleBtn)
        toggleBtn.minimumHeight = Ui.dp(ctx, 52)
        col.addView(toggleBtn, LinearLayout.LayoutParams(-1, -2))
        col.addView(Ui.text(ctx, "记录管理", 19f, Ui.INK, bold = true).apply { Ui.margin(this, 0, 22, 0, 8, ctx) })
        (timelineList.parent as? ViewGroup)?.removeView(timelineList)
        refreshTimeline(force = true)
        col.addView(timelineList, LinearLayout.LayoutParams(-1, -2))
        col.addView(Ui.text(ctx, "开发设置", 19f, Ui.INK, bold = true).apply { Ui.margin(this, 0, 24, 0, 4, ctx) })
        (settingsForm.view.parent as? ViewGroup)?.removeView(settingsForm.view)
        settingsForm.view.setPadding(0, 0, 0, 0)
        col.addView(settingsForm.view, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(col, FrameLayout.LayoutParams(-1, -2))
        return scroll
    }
    private fun buildHeader() {
        headerContainer.removeAllViews()
        headerContainer.visibility = if (activeTab == TAB_ACTIVE) View.GONE else View.VISIBLE
        homeTitle = null
        val ctx = this
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        when (activeTab) {
            TAB_GUARD -> {
                col.addView(Ui.text(ctx, "守护管理", 11.5f, Ui.TEAL, bold = true))
                val running = isRunning()
                val t = Ui.text(ctx, if (running) "小安在听" else "小安在等你", 29f, Ui.INK, bold = true, lineSpacing = 1.1f)
                Ui.margin(t, 0, 3, 0, 0, ctx)
                homeTitle = t
                col.addView(t)
            }
            TAB_TIMELINE -> {
                col.addView(Ui.text(ctx, "记录管理", 11.5f, Ui.TEAL, bold = true))
                val t = Ui.text(ctx, "记录", 28f, Ui.INK, bold = true, lineSpacing = 1.1f)
                Ui.margin(t, 0, 3, 0, 0, ctx)
                col.addView(t)
            }
            TAB_SETTINGS -> {
                val t = Ui.text(ctx, "管理", 28f, Ui.INK, bold = true, lineSpacing = 1.1f)
                col.addView(t)
            }            TAB_ACTIVE -> {
                val t = Ui.text(ctx, "", 1f, Ui.INK)
                Ui.margin(t, 0, 3, 0, 0, ctx)
                col.addView(t)
            }
        }
        row.addView(col)
        if (activeTab == TAB_TIMELINE || activeTab == TAB_SETTINGS) {
            val pill = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.rounded(Ui.TEAL_SOFT, 999f, context = ctx)
                setPadding(Ui.dp(ctx, 9), Ui.dp(ctx, 5), Ui.dp(ctx, 9), Ui.dp(ctx, 5))
            }
            pill.addView(
                Ui.icon(ctx, Icons.LOCK, 12, Ui.TEAL_DEEP, 1.6f),
                LinearLayout.LayoutParams(Ui.dp(ctx, 12), Ui.dp(ctx, 12)).apply { marginEnd = Ui.dp(ctx, 4) }
            )
            pill.addView(Ui.text(ctx, "仅本机", 10.5f, Ui.TEAL_DEEP, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 3)
            })
        } else {
            row.addView(buildSwapButton(), LinearLayout.LayoutParams(Ui.dp(ctx, 48), Ui.dp(ctx, 48)))
        }
        headerContainer.addView(row)
    }

    private fun buildSwapButton(): FrameLayout {
        val ctx = this
        val btn = FrameLayout(ctx).apply {
            background = Ui.ripple(Ui.rounded(0xB8FFFDF8.toInt(), 13f, Ui.LINE, 1f, ctx), 0x220E6B5C)
            isClickable = true
            isFocusable = true
            contentDescription = "切换角色"
            setOnClickListener { switchRole() }
        }
        btn.addView(
            Ui.icon(ctx, Icons.SWAP, 19, 0xFF45544E.toInt(), 1.7f),
            FrameLayout.LayoutParams(Ui.dp(ctx, 19), Ui.dp(ctx, 19), Gravity.CENTER)
        )
        return btn
    }

    private fun spriteFrame(sheet: Bitmap, columns: Int, rows: Int, frame: Int): Bitmap {
        val frameWidth = sheet.width / columns
        val frameHeight = sheet.height / rows
        return Bitmap.createBitmap(sheet, (frame % columns) * frameWidth, (frame / columns) * frameHeight, frameWidth, frameHeight)
    }

    private fun startSpriteAnimation(image: ImageView, sheetRes: Int, columns: Int, rows: Int, frameCount: Int, frameMs: Long) {
        val sheet = BitmapFactory.decodeResource(resources, sheetRes)
        var frame = 0
        image.post(object : Runnable {
            override fun run() {
                if (image.windowToken == null) return
                image.setImageBitmap(spriteFrame(sheet, columns, rows, frame))
                frame = (frame + 1) % frameCount
                image.postDelayed(this, frameMs)
            }
        })
    }
    private fun startBlinkAnimation(image: ImageView) {
        val sheet = BitmapFactory.decodeResource(resources, R.drawable.xiaoan_sprout_blink)
        image.setImageBitmap(spriteFrame(sheet, 4, 1, 0))
        image.postDelayed(object : Runnable {
            override fun run() {
                if (image.windowToken == null) return
                image.setImageBitmap(spriteFrame(sheet, 4, 1, 1))
                image.postDelayed({
                    if (image.windowToken == null) return@postDelayed
                    image.setImageBitmap(spriteFrame(sheet, 4, 1, 2))
                    image.postDelayed({
                        if (image.windowToken == null) return@postDelayed
                        image.setImageBitmap(spriteFrame(sheet, 4, 1, 3))
                        image.postDelayed(this, 3200L)
                    }, 90L)
                }, 90L)
            }
        }, 3200L)
    }
    private fun buildActivePage(): LinearLayout {
        val ctx = this
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        // 首页不显示“正在采集”状态条，也不提供停止按钮：守护在后台静默自动运行。
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), Ui.dp(ctx, 2), Ui.dp(ctx, 22), Ui.dp(ctx, 20))
        }
        // 首页内嵌“打给小安”语音助手：点击图标直接在本页录音，不跳转页面。
        heroCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 20), Ui.dp(ctx, 18), Ui.dp(ctx, 18))
            background = Ui.rounded(Ui.SURFACE, 22f, Ui.LINE, 1f, ctx)
            isEnabled = true
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "打给小安，点一下直接说话"
            setOnClickListener { onHeroTap() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 14)
            }
        }
        // 小安精灵图：叶片开合漂浮，眨眼精灵表叠加在上层。
        val spriteLayer = FrameLayout(ctx)
        val sprout = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val blink = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        spriteLayer.addView(sprout, FrameLayout.LayoutParams(-1, -1))
        spriteLayer.addView(blink, FrameLayout.LayoutParams(-1, -1))
        heroCard.addView(spriteLayer, LinearLayout.LayoutParams(Ui.dp(ctx, 124), Ui.dp(ctx, 124)))
        startSpriteAnimation(sprout, R.drawable.xiaoan_sprout_leaves, 4, 3, 12, 105L)
        startBlinkAnimation(blink)
        heroTitle = Ui.text(ctx, "打给小安", 28f, Ui.INK, bold = true, gravity = Gravity.CENTER).apply {
            Ui.margin(this, 0, 10, 0, 0, ctx)
        }
        heroCard.addView(heroTitle)
        heroSubtitle = Ui.text(ctx, "点一下，直接说出你的问题", 16f, Ui.MUTED, gravity = Gravity.CENTER).apply {
            Ui.margin(this, 0, 12, 0, 0, ctx)
        }
        heroCard.addView(heroSubtitle)
        heroNote = Ui.text(ctx, "小安会用语音回答你；判断有危险时会立即提醒家人。", 13.5f, Ui.MUTED_2, gravity = Gravity.CENTER, lineSpacing = 1.35f).apply {
            Ui.margin(this, 0, 8, 0, 0, ctx)
        }
        heroCard.addView(heroNote)
        col.addView(heroCard)

        // 首页内显示问答与提醒结果（不跳转页面）。
        askPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 14))
            background = Ui.rounded(Ui.SURFACE, 18f, Ui.LINE, 1f, ctx)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 14)
            }
        }
        askHeard = Ui.text(ctx, "", 16f, Ui.MUTED, lineSpacing = 1.4f).apply { visibility = View.GONE }
        askPanel.addView(askHeard)
        askAnswer = Ui.text(ctx, "", 21f, Ui.INK, lineSpacing = 1.45f).apply {
            setTextIsSelectable(true)
            visibility = View.GONE
            Ui.margin(this, 0, 8, 0, 0, ctx)
        }
        askPanel.addView(askAnswer)
        askNotice = Ui.text(ctx, "", 17f, Ui.RED_DEEP, lineSpacing = 1.4f).apply {
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
            background = Ui.rounded(Ui.RED_SOFT, 12f, 0x33B42318, 1f, ctx)
            visibility = View.GONE
            Ui.margin(this, 0, 10, 0, 0, ctx)
        }
        askPanel.addView(askNotice)
        askOpStatus = Ui.text(ctx, "", 17f, Ui.TEAL_DEEP, bold = true, lineSpacing = 1.4f).apply {
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
            background = Ui.rounded(Ui.TEAL_SOFT, 12f, 0x330E6B5C, 1f, ctx)
            visibility = View.GONE
            Ui.margin(this, 0, 10, 0, 0, ctx)
        }
        askPanel.addView(askOpStatus)
        askAccessBtn = Ui.primaryButton(ctx, "去开启“小安屏幕操作”权限", Ui.TEAL_SOFT, Ui.TEAL_DEEP, minHeightDp = 46).apply {
            visibility = View.GONE
            Ui.margin(this, 0, 10, 0, 0, ctx)
            setOnClickListener {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: Exception) {
                }
            }
        }
        askPanel.addView(askAccessBtn)
        askExitBtn = Ui.primaryButton(ctx, "取消这次提问", Ui.TEAL_SOFT, Ui.TEAL_DEEP, minHeightDp = 46).apply {
            visibility = View.GONE
            Ui.margin(this, 0, 10, 0, 0, ctx)
            setOnClickListener {
                if (askState == AskState.OPERATING) ScreenControl.requestStop()
                else cancelAskAndResume()
            }
        }
        askPanel.addView(askExitBtn)
        col.addView(askPanel)

        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(Ui.dp(ctx, 22), Ui.dp(ctx, 96), Ui.dp(ctx, 22), Ui.dp(ctx, 30))


        scroll.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun buildDisabledServiceRow(entry: ActiveHomeUiLogic.Entry, icon: Int): LinearLayout {
        val ctx = this
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 13), Ui.dp(ctx, 12), Ui.dp(ctx, 13), Ui.dp(ctx, 12))
            minimumHeight = Ui.dp(ctx, 60)
            isEnabled = false
            isClickable = false
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = ActiveHomeUiLogic.entryDescription(entry)
        }
        row.addView(
            Ui.icon(ctx, icon, 22, Ui.TEAL, 1.7f),
            LinearLayout.LayoutParams(Ui.dp(ctx, 22), Ui.dp(ctx, 22)).apply { marginEnd = Ui.dp(ctx, 11) }
        )
        // Ui.text 默认 MATCH_PARENT；在横向行里必须显式给名称权重与提示 WRAP，否则提示会占满整行把名称挤成 0 宽。
        row.addView(Ui.text(ctx, entry.title, 18f, 0xFF33443E.toInt(), bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        row.addView(Ui.text(ctx, entry.notice, 13f, 0xFF7A6C58.toInt(), bold = true, gravity = Gravity.CENTER).apply {
            setPadding(Ui.dp(ctx, 9), Ui.dp(ctx, 4), Ui.dp(ctx, 9), Ui.dp(ctx, 4))
            background = Ui.rounded(0xFFF4F1EA.toInt(), 999f, 0x331C2A27, 1f, ctx)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = Ui.dp(ctx, 8)
                gravity = Gravity.CENTER_VERTICAL
            }
        })
        return row
    }

    // ================= 首页内嵌“问小安”语音助手（不跳转页面） =================

    private fun onHeroTap() {
        when (askState) {
            AskState.LISTENING -> askRecording = false // 说完：再点一下结束收音
            AskState.PAUSING, AskState.TRANSCRIBING, AskState.THINKING, AskState.SPEAKING, AskState.OPERATING -> Unit // 处理中忽略重复点击
            AskState.IDLE, AskState.DONE, AskState.ERROR -> beginAsk()
        }
    }

    private fun beginAsk() {
        if (askState == AskState.PAUSING || askState == AskState.LISTENING ||
            askState == AskState.TRANSCRIBING || askState == AskState.THINKING ||
            askState == AskState.SPEAKING || askState == AskState.OPERATING) return
        val seq = ++askSeq
        askCancelled = false
        askRecording = false
        speakLatch = null
        speakOutcome = ""
        askHeardText = ""
        askAnswerText = ""
        askNoticeText = ""
        askErrorText = ""
        askOpText = ""
        askOpNeedAccess = false
        askFamilySent = false
        askState = AskState.PAUSING
        lastAskSig = ""
        refreshAskUi()
        if (isRunning()) {
            // 守护进行中：先自动暂停（释放麦克风），问完再自动重启，老人无需操作。
            val base = AppState.elderStartedElapsed.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
            if (!GuardHandoff.arm(base) || !ElderService.requestStop(this)) {
                GuardHandoff.disarm()
                askState = AskState.ERROR
                askErrorText = "小安正在忙，请稍后再试。"
                lastAskSig = ""
                refreshAskUi()
                return
            }
            awaitAskGuardPaused(seq, SystemClock.elapsedRealtime() + 1500L)
        } else {
            startAskRecording(seq)
        }
    }

    private fun awaitAskGuardPaused(seq: Int, deadline: Long) {
        if (seq != askSeq || askCancelled) return
        if (!ElderService.running && !AppState.elderRunning) {
            startAskRecording(seq)
            return
        }
        if (SystemClock.elapsedRealtime() >= deadline) {
            GuardHandoff.disarm()
            askState = AskState.ERROR
            askErrorText = "守护暂停未完成，请再点一下重试。"
            lastAskSig = ""
            refreshAskUi()
            return
        }
        mainHandler.postDelayed({ awaitAskGuardPaused(seq, deadline) }, 40L)
    }

    private fun startAskRecording(seq: Int) {
        if (seq != askSeq || askCancelled) return
        askState = AskState.LISTENING
        askRecording = true
        lastAskSig = ""
        refreshAskUi()
        thread(name = "xiaoan-ask") {
            val pcm = java.io.ByteArrayOutputStream()
            var failure: String? = null
            try {
                val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val mic = AudioRecord(
                    MediaRecorder.AudioSource.MIC, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, 16000)
                )
                val buf = ShortArray(1600) // 100ms @16k mono 16-bit
                val outBytes = ByteArray(3200)
                var noise = 0.0
                var speechSeen = false
                var speechFrames = 0
                var silenceMs = 0
                var totalMs = 0
                try {
                    if (mic.state != AudioRecord.STATE_INITIALIZED) throw IOException("录音器未初始化")
                    mic.startRecording()
                    while (askRecording && !askCancelled && totalMs < 12000) {
                        val n = mic.read(buf, 0, buf.size)
                        if (n <= 0) {
                            failure = "录音失败"
                            break
                        }
                        var sum = 0.0
                        for (i in 0 until n) {
                            val v = buf[i].toDouble()
                            sum += v * v
                            val iv = buf[i].toInt()
                            outBytes[i * 2] = (iv and 0xFF).toByte()
                            outBytes[i * 2 + 1] = ((iv shr 8) and 0xFF).toByte()
                        }
                        pcm.write(outBytes, 0, n * 2)
                        totalMs += 100
                        val rms = sqrt(sum / n)
                        if (!speechSeen) {
                            noise = if (noise == 0.0) rms else noise * 0.97 + rms * 0.03
                            if (totalMs >= 200 && rms > max(420.0, noise * 2.4)) {
                                speechSeen = true
                                speechFrames = 1
                                silenceMs = 0
                            } else if (totalMs >= 8000) {
                                askRecording = false // 一直没听到说话
                            }
                        } else {
                            if (rms > max(420.0, noise * 2.4)) {
                                speechFrames += 1
                                silenceMs = 0
                            } else {
                                silenceMs += 100
                            }
                            if (speechFrames >= 3 && silenceMs >= 1200) askRecording = false
                        }
                    }
                } finally {
                    askRecording = false
                    try { if (mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) mic.stop() } catch (_: Exception) {}
                    try { mic.release() } catch (_: Exception) {}
                }
            } catch (e: SecurityException) {
                failure = "请允许麦克风权限，才能问小安。"
            } catch (e: Exception) {
                failure = "麦克风暂时不可用，请稍后再试。"
            }
            if (seq != askSeq || askCancelled) return@thread
            if (failure != null) {
                runOnUiThread {
                    if (seq != askSeq || askCancelled) return@runOnUiThread
                    askState = AskState.ERROR
                    askErrorText = failure ?: "麦克风暂时不可用"
                    lastAskSig = ""
                    refreshAskUi()
                    resumeGuardAfterAsk()
                }
                return@thread
            }
            runOnUiThread {
                if (seq != askSeq || askCancelled) return@runOnUiThread
                askState = AskState.TRANSCRIBING
                lastAskSig = ""
                refreshAskUi()
            }
            val data = pcm.toByteArray()
            val text: String? = try {
                LocalSpeech.decode(applicationContext, data)
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
            if (seq != askSeq || askCancelled) return@thread
            if (text.isNullOrBlank()) {
                runOnUiThread {
                    if (seq != askSeq || askCancelled) return@runOnUiThread
                    askState = AskState.ERROR
                    askErrorText = "没听清，请再点一下重说。"
                    lastAskSig = ""
                    refreshAskUi()
                    resumeGuardAfterAsk()
                }
                return@thread
            }
            askHeardText = text
            runOnUiThread {
                if (seq != askSeq || askCancelled) return@runOnUiThread
                askState = AskState.THINKING
                lastAskSig = ""
                refreshAskUi()
            }
            val config = Config.loadElder(applicationContext)
            var reply: String
            var dangerous: Boolean
            var operate: Boolean
            var assist: Boolean
            val cityHint = try { LocationMemory.resolveCity(applicationContext, text) } catch (_: Exception) { "" }
            // 连续对话 + 长期记忆：带上最近几轮问答、长期事实与相关旧对话；小安先到记忆里找再回答。
            val memoryContext = try { LongTermMemory.contextFor(applicationContext, text) } catch (_: Exception) { null }
            try {
                val verdict = QuestionSafety.parseModelReply(Gpt.ask(config, text, cityHint, memoryContext), text)
                reply = verdict.answer
                dangerous = verdict.dangerous
                operate = verdict.operate && !verdict.dangerous
                assist = verdict.assist && !verdict.dangerous
                try {
                    LongTermMemory.addTurn(applicationContext, text, reply)
                    LongTermMemory.rememberFromTurn(applicationContext, text, verdict.remember)
                } catch (_: Exception) {
                }
            } catch (e: Exception) {
                reply = QuestionSafety.friendlyModelError(e)
                // 模型不可用时仍按本地强危险信号兜底，避免危险问题漏报给子女端。
                dangerous = QuestionSafety.looksDangerous(text)
                operate = false
                assist = false
            }
            // 小安的回答改为语音播报（不再用文字展示）；守护保持暂停直到小安说完，避免把喇叭声当成老人说话。
            askOpText = "小安正在说话…"
            runOnUiThread {
                if (seq != askSeq || askCancelled) return@runOnUiThread
                askState = AskState.SPEAKING
                lastAskSig = ""
                refreshAskUi()
            }
            var pushed = false
            if (dangerous) {
                pushed = QuestionSafety.pushDanger(config, question = text)
                if (seq == askSeq && !askCancelled) {
                    askNoticeText = if (pushed) "已提醒家人留意，请保持电话畅通。"
                    else "没能自动提醒家人，请直接联系家人；紧急情况请拨打 120 / 119 / 110。"
                    runOnUiThread {
                        if (seq == askSeq && !askCancelled) {
                            lastAskSig = ""
                            refreshAskUi()
                        }
                    }
                }
            }
            val speakResult = speakBlocking(reply, 30000L)
            if (seq != askSeq || askCancelled) return@thread
            if (speakResult.startsWith("unavailable")) {
                // 仅当手机没有可用中文语音引擎时退回文字显示，并明确提示原因。
                askAnswerText = reply
                askOpText = "语音回答暂时不可用，已改为文字显示。"
            } else {
                askOpText = ""
            }
            runOnUiThread {
                if (seq != askSeq || askCancelled) return@runOnUiThread
                askState = AskState.DONE
                lastAskSig = ""
                refreshAskUi()
            }
            // 问小安根据老人的明确需求，直接向子女发送协助请求（无需再前往其他页面）。
            if (assist && seq == askSeq && !askCancelled) {
                askOpText = "正在把需求发给家人…"
                runOnUiThread {
                    if (seq == askSeq && !askCancelled) {
                        lastAskSig = ""
                        refreshAskUi()
                    }
                }
                askFamilySent = try {
                    AssistRemote.requestHelp(config, text)
                    true
                } catch (_: Exception) {
                    false
                }
                if (seq == askSeq && !askCancelled) {
                    askOpText = if (askFamilySent)
                        "已把需求发给家人，家人可以让小安帮忙操作手机。操作时屏幕上会显示“停止”按钮。"
                    else
                        "协助请求没有发出去，请检查家庭后端连接后再试。"
                    runOnUiThread {
                        if (seq == askSeq && !askCancelled) {
                            lastAskSig = ""
                            refreshAskUi()
                        }
                    }
                }
            }
            // 老人要求小安直接操作手机：由屏幕操作 Agent 根据目标逐步控制当前手机。
            var opRecord = ""
            if (operate && seq == askSeq && !askCancelled) {
                // 操作会打开其他应用（如系统设置），离开本页后不能再从后台启动前台守护；
                // 因此先趁小安仍在前台时恢复守护，再开始屏幕操作。
                runOnUiThread { if (seq == askSeq && !askCancelled) resumeGuardAfterAsk() }
                askOpText = "小安正在操作手机屏幕…"
                runOnUiThread {
                    if (seq == askSeq && !askCancelled) {
                        askState = AskState.OPERATING
                        lastAskSig = ""
                        refreshAskUi()
                    }
                }
                val opResult = ScreenAgent.run(config, text) { progress ->
                    if (seq == askSeq && !askCancelled) {
                        askOpText = progress
                        runOnUiThread {
                            if (seq == askSeq && !askCancelled) {
                                lastAskSig = ""
                                refreshAskUi()
                            }
                        }
                    }
                }
                opRecord = when (opResult.outcome) {
                    "DONE" -> "已完成：${opResult.message}"
                    "STOPPED" -> "已停止操作"
                    "HANDOVER" -> opResult.message
                    else -> "未能操作：${opResult.message}"
                }
                if (seq == askSeq && !askCancelled) {
                    askOpNeedAccess = opResult.outcome == "NEED_ACCESSIBILITY"
                    askOpText = opRecord
                    runOnUiThread {
                        if (seq == askSeq && !askCancelled) {
                            askState = AskState.DONE
                            lastAskSig = ""
                            refreshAskUi()
                        }
                    }
                }
            }
            val saved = runCatching {
                val dir = File(filesDir, "conversations").apply { mkdirs() }
                val sb = StringBuilder("# 问小安\n\n## 提问\n\n${text.prependIndent()}\n\n## 回复\n\n${reply.prependIndent()}\n")
                if (dangerous) {
                    sb.append("\n## 家人提醒\n\n")
                        .append(if (pushed) "已发送安全提醒（仅事件摘要，不含提问原文）。" else "未能发送安全提醒。")
                        .append("\n")
                }
                if (assist) {
                    sb.append("\n## 家人协助\n\n")
                        .append(if (askFamilySent) "已向子女发送协助请求。" else "未能发送协助请求。")
                        .append("\n")
                }
                if (operate && opRecord.isNotBlank()) {
                    sb.append("\n## 屏幕操作\n\n").append(opRecord).append("\n")
                }
                File(dir, "question_${UUID.randomUUID()}.md").writeText(sb.toString(), Charsets.UTF_8)
            }.isSuccess
            if (!saved && seq == askSeq && !askCancelled) {
                askOpText = "本机记录保存失败。"
            }
            runOnUiThread {
                if (seq != askSeq || askCancelled) return@runOnUiThread
                resumeGuardAfterAsk()
                lastAskSig = ""
                refreshAskUi()
            }
        }
    }

    /**
     * 在后台提问线程里等待小安把回答说完（TTS 必须在主线程调用）。
     * 返回 "done" / "unavailable:<原因>" / "timeout" / "stopped"。
     * 守护在这段时间保持暂停，避免把喇叭里的小安声音当成老人说话采集进去。
     */
    private fun speakBlocking(text: String, timeoutMs: Long): String {
        val latch = CountDownLatch(1)
        speakOutcome = ""
        speakLatch = latch
        runOnUiThread {
            val speaker = voice
            if (speaker == null) {
                speakOutcome = "unavailable:语音播报不可用"
                latch.countDown()
                return@runOnUiThread
            }
            speaker.speak(
                text,
                onDone = {
                    if (speakLatch === latch) {
                        speakOutcome = "done"
                        latch.countDown()
                    }
                },
                onUnavailable = { reason ->
                    if (speakLatch === latch) {
                        speakOutcome = "unavailable:$reason"
                        latch.countDown()
                    }
                }
            )
        }
        val finished = try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            false
        }
        if (speakLatch === latch) speakLatch = null
        return when {
            !finished -> "timeout"
            speakOutcome.isNotEmpty() -> speakOutcome
            else -> "stopped"
        }
    }

    /** 本轮问小安结束（回答完成或失败）：自动重启刚刚为提问而暂停的守护，老人无需操作。 */
    private fun resumeGuardAfterAsk() {
        if (GuardHandoff.armed) GuardHandoff.resumeIfArmed(applicationContext)
        lastActiveSig = ""
        lastAskSig = ""
        refreshAskUi()
    }

    /** 取消正在进行的提问/收音，并恢复守护（例如切换到其他页或离开老人端时）。 */
    private fun cancelAskAndResume() {
        cancelAskInternal()
        if (GuardHandoff.armed) GuardHandoff.resumeIfArmed(applicationContext)
        lastAskSig = ""
        refreshAskUi()
    }

    private fun cancelAskInternal() {
        val active = askState == AskState.PAUSING || askState == AskState.LISTENING ||
            askState == AskState.TRANSCRIBING || askState == AskState.THINKING ||
            askState == AskState.SPEAKING || askState == AskState.OPERATING
        if (askState == AskState.OPERATING) ScreenControl.requestStop()
        if (askState == AskState.SPEAKING) {
            // 停止语音播报并放行等待中的提问线程，随后由调用方恢复守护。
            voice?.stop()
            speakOutcome = "stopped"
            speakLatch?.countDown()
        }
        askSeq++
        askCancelled = true
        askRecording = false
        if (active) {
            askState = AskState.IDLE
            askHeardText = ""
            askAnswerText = ""
            askNoticeText = ""
            askErrorText = ""
            askOpText = ""
            askOpNeedAccess = false
            askFamilySent = false
        }
    }

    private fun refreshActivePageUi() {
        if (!::heroCard.isInitialized) return
        refreshAskUi()
    }

    private fun refreshAskUi() {
        if (!::heroCard.isInitialized) return
        val running = isRunning()
        val busy = askState == AskState.PAUSING || askState == AskState.LISTENING ||
            askState == AskState.TRANSCRIBING || askState == AskState.THINKING ||
            askState == AskState.SPEAKING || askState == AskState.OPERATING
        val sig = listOf(
            askState.name, askHeardText, askAnswerText, askNoticeText, askErrorText, askOpText,
            askOpNeedAccess, askFamilySent, running
        ).joinToString("|")
        if (sig == lastAskSig) return
        lastAskSig = sig
        when (askState) {
            AskState.IDLE, AskState.DONE, AskState.ERROR -> {
                heroTitle.text = "打给小安"
                heroSubtitle.text = if (askState == AskState.DONE) "再点一下，可以继续问" else "点一下，直接说出你的问题"
                heroCard.alpha = 1f
            }
            AskState.PAUSING -> {
                heroTitle.text = "小安准备听你说…"
                heroSubtitle.text = "请稍等"
                heroCard.alpha = 0.85f
            }
            AskState.LISTENING -> {
                heroTitle.text = "正在听，请说话…"
                heroSubtitle.text = "说完请再点一下，小安就回答你"
                heroCard.alpha = 1f
            }
            AskState.TRANSCRIBING -> {
                heroTitle.text = "小安正在整理你的话…"
                heroSubtitle.text = "本机转成文字，请稍等"
                heroCard.alpha = 0.85f
            }
            AskState.THINKING -> {
                heroTitle.text = "小安正在想…"
                heroSubtitle.text = "马上回答你"
                heroCard.alpha = 0.85f
            }
            AskState.SPEAKING -> {
                heroTitle.text = "小安正在回答…"
                heroSubtitle.text = "请听小安说，可点“停止播放”"
                heroCard.alpha = 1f
            }
            AskState.OPERATING -> {
                heroTitle.text = "小安正在操作手机…"
                heroSubtitle.text = "正在替你操作屏幕，可点“停止操作”"
                heroCard.alpha = 1f
            }
        }
        heroCard.contentDescription = heroTitle.text.toString() + "，" + heroSubtitle.text.toString()
        val showPanel = busy || askHeardText.isNotBlank() || askAnswerText.isNotBlank() ||
            askNoticeText.isNotBlank() || askErrorText.isNotBlank() || askOpText.isNotBlank()
        askPanel.visibility = if (showPanel) View.VISIBLE else View.GONE
        when {
            askErrorText.isNotBlank() -> {
                askHeard.text = askErrorText
                askHeard.visibility = View.VISIBLE
            }
            askHeardText.isNotBlank() -> {
                askHeard.text = "你问的是：" + askHeardText
                askHeard.visibility = View.VISIBLE
            }
            askState == AskState.LISTENING -> {
                askHeard.text = "正在听你说话…"
                askHeard.visibility = View.VISIBLE
            }
            else -> askHeard.visibility = View.GONE
        }
        askAnswer.visibility = if (askAnswerText.isNotBlank()) View.VISIBLE else View.GONE
        askAnswer.text = askAnswerText
        askNotice.visibility = if (askNoticeText.isNotBlank()) View.VISIBLE else View.GONE
        askNotice.text = askNoticeText
        askOpStatus.visibility = if (askOpText.isNotBlank()) View.VISIBLE else View.GONE
        askOpStatus.text = askOpText
        askAccessBtn.visibility = if (askOpNeedAccess) View.VISIBLE else View.GONE
        askExitBtn.visibility = if (busy) View.VISIBLE else View.GONE
        askExitBtn.text = when (askState) {
            AskState.OPERATING -> "停止操作"
            AskState.SPEAKING -> "停止播放"
            else -> "取消这次提问"
        }
    }

    private fun buildHomePage(): ScrollView {
        val ctx = this
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), 0, Ui.dp(ctx, 22), Ui.dp(ctx, 24))
        }

        // 主状态卡：运行中深青绿渐变，暂停时暖白描边
        guardCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 15), Ui.dp(ctx, 14), Ui.dp(ctx, 15), Ui.dp(ctx, 14))
            background = Ui.rounded(Ui.SURFACE, 22f, Ui.LINE, 1f, ctx)
            elevation = Ui.dpFloat(ctx, 2f)
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        guardPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 9), Ui.dp(ctx, 4), Ui.dp(ctx, 9), Ui.dp(ctx, 4))
            background = Ui.rounded(0xFFEEF3EF.toInt(), 999f, context = ctx)
        }
        guardPulse = View(ctx).apply { background = Ui.oval(0xFF9AA7A1.toInt(), context = ctx) }
        guardPill.addView(guardPulse, LinearLayout.LayoutParams(Ui.dp(ctx, 6), Ui.dp(ctx, 6)).apply { marginEnd = Ui.dp(ctx, 6) })
        guardPillText = Ui.text(ctx, "守护已暂停", 13f, 0xFF4D5D56.toInt(), bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        guardPill.addView(guardPillText)
        top.addView(guardPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        top.addView(Space(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        guardTime = Ui.text(ctx, "随时可以开始", 13f, Ui.MUTED_2, gravity = Gravity.END).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        top.addView(guardTime)
        guardCard.addView(top)

        val mainRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        Ui.margin(mainRow, 0, 10, 0, 8, ctx)
        micOrb = FrameLayout(ctx)
        micOrb.clipChildren = false
        micOrb.clipToPadding = false
        val leafSprite = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val blinkSprite = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val spriteLayers = FrameLayout(ctx)
        spriteLayers.addView(leafSprite, FrameLayout.LayoutParams(-1, -1))
        spriteLayers.addView(blinkSprite, FrameLayout.LayoutParams(-1, -1))
        micOrb.addView(spriteLayers, FrameLayout.LayoutParams(Ui.dp(ctx, 80), Ui.dp(ctx, 80), Gravity.CENTER))
        startSpriteAnimation(leafSprite, R.drawable.xiaoan_sprout_leaves, 4, 3, 12, 150L)
        startBlinkAnimation(blinkSprite)
        mainRow.addView(micOrb, LinearLayout.LayoutParams(Ui.dp(ctx, 84), Ui.dp(ctx, 84)))
        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Ui.dp(ctx, 11)
            }
        }
        guardTitle = Ui.text(ctx, "点一下，开始守护", 24f, Ui.INK, bold = true, lineSpacing = 1.25f)
        guardDesc = Ui.text(ctx, "进入老人端会自动开启守护，\n也可以随时暂停。", 18f, 0xFF5A6862.toInt(), lineSpacing = 1.4f)
        Ui.margin(guardDesc, 0, 4, 0, 0, ctx)
        textCol.addView(guardTitle)
        textCol.addView(guardDesc)
        mainRow.addView(textCol)
        guardCard.addView(mainRow)

        val note = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        Ui.margin(note, 0, 0, 0, 10, ctx)
        guardNoteIcon = Ui.icon(ctx, Icons.LOCK, 15, 0xFF67756F.toInt(), 1.6f)
        note.addView(guardNoteIcon, LinearLayout.LayoutParams(Ui.dp(ctx, 15), Ui.dp(ctx, 15)).apply { marginEnd = Ui.dp(ctx, 6) })
        guardNoteText = Ui.text(ctx, "只存文字到这台手机 · 音频处理完即删", 14.5f, 0xFF67756F.toInt()).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        note.addView(guardNoteText)
        guardCard.addView(note)

        toggleBtn = Ui.text(ctx, "开始守护", 18f, Ui.WHITE, bold = true, gravity = Gravity.CENTER).apply {
            minimumHeight = Ui.dp(ctx, 50)
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12))
            background = Ui.ripple(Ui.rounded(Ui.TEAL, 14f, context = ctx), 0x33FFFFFF)
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleGuard() }
        }
        guardCard.addView(toggleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(guardCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        guardCard.visibility = View.GONE

        // 前台服务胶囊
        val chip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10), Ui.dp(ctx, 6))
            background = Ui.rounded(0xB8FFFDF8.toInt(), 999f, 0x141C2A27, 1f, ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 8)
            }
        }
        chip.addView(
            Ui.icon(ctx, Icons.BELL, 12, 0xFF607069.toInt(), 1.6f),
            LinearLayout.LayoutParams(Ui.dp(ctx, 12), Ui.dp(ctx, 12)).apply { marginEnd = Ui.dp(ctx, 6) }
        )
        serviceChipText = Ui.text(ctx, "开始守护后显示常驻通知", 13.5f, 0xFF607069.toInt()).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        chip.addView(serviceChipText)
        col.addView(chip)

        // 真实状态提示：缺配置/权限或运行错误时明确显示；普通状态保持简洁。
        warningBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(Ui.dp(ctx, 11), Ui.dp(ctx, 9), Ui.dp(ctx, 11), Ui.dp(ctx, 9))
            background = Ui.rounded(Ui.AMBER_SOFT, 12f, 0x339A5B0A, 1f, ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 9)
            }
            visibility = View.GONE
        }
        warningIcon = Ui.icon(ctx, Icons.ALERT, 16, 0xFF74521F.toInt(), 1.8f)
        warningBox.addView(
            warningIcon,
            LinearLayout.LayoutParams(Ui.dp(ctx, 16), Ui.dp(ctx, 16)).apply {
                topMargin = Ui.dp(ctx, 2)
                marginEnd = Ui.dp(ctx, 7)
            }
        )
        warningText = Ui.text(ctx, "", 14f, 0xFF74521F.toInt(), bold = true, lineSpacing = 1.45f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        warningBox.addView(warningText)
        col.addView(warningBox)

        // 真实模式固定说明（LIVE.md：音频送模型处理、完整记录仅存本机；无样例入口）
        val realNote = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 11), Ui.dp(ctx, 12), Ui.dp(ctx, 11))
            background = Ui.rounded(0xB8FBF0DC.toInt(), 13f, 0x299A5B0A, 1f, ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 10)
            }
        }
        realNote.addView(Ui.text(ctx, "真实模式 · 语音守护", 14.5f, 0xFF74521F.toInt(), bold = true))
        realNote.addView(Ui.text(ctx, "对着手机说话即可；语音在这台手机上转成文字，文字会发送到模型服务分析；完整记录只保存在这台手机。修改配置后下次开始守护生效。", 14f, 0xFF74521F.toInt(), lineSpacing = 1.45f).apply {
            Ui.margin(this, 0, 4, 0, 0, ctx)
        })
        col.addView(realNote)

        // 本机最近记录
        val recentHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 16)
            }
        }
        recentHead.addView(Ui.text(ctx, "本机最近记录", 18f, Ui.INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val viewAll = Ui.text(ctx, "查看全部", 14.5f, Ui.TEAL_DEEP, bold = true, gravity = Gravity.CENTER).apply {
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            isClickable = true
            isFocusable = true
            minimumHeight = Ui.dp(ctx, 48)
            setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { selectTab(TAB_TIMELINE) }
        }
        recentHead.addView(viewAll)
        col.addView(recentHead)
        recentContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 6)
            }
        }
        col.addView(recentContainer)

        scroll.addView(
            col,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return scroll
    }

    private fun buildTimelinePage(): ScrollView {
        val ctx = this
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), 0, Ui.dp(ctx, 22), Ui.dp(ctx, 24))
        }
        val banner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
            background = Ui.rounded(0xCCFFFDF8.toInt(), 14f, 0x240E6B5C, 1f, ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 12)
            }
        }
        banner.addView(
            Ui.icon(ctx, Icons.LOCK, 15, Ui.TEAL, 1.6f),
            LinearLayout.LayoutParams(Ui.dp(ctx, 15), Ui.dp(ctx, 15)).apply {
                topMargin = Ui.dp(ctx, 1)
                marginEnd = Ui.dp(ctx, 8)
            }
        )
        banner.addView(Ui.text(ctx, "完整文字只保存在这台手机，不会上传给后端，也不会发给子女。", 15.5f, 0xFF46554F.toInt(), lineSpacing = 1.45f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        col.addView(banner)

        val dayRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        dayRow.addView(Ui.text(ctx, dayLabel(), 15f, 0xFF5E6C66.toInt(), bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        timelineCount = Ui.text(ctx, "共 0 段", 13.5f, 0xFF8A958F.toInt(), gravity = Gravity.END).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        dayRow.addView(timelineCount)
        col.addView(dayRow)

        timelineList = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 8)
            }
        }
        col.addView(timelineList)
        scroll.addView(
            col,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return scroll
    }

    private fun refreshTimeline(force: Boolean) {
        val ctx = this
        val rows = try { db.recentSegments(60) } catch (_: Exception) { emptyList() }
        val sig = rows.joinToString("|") { "${it.eventId}:${it.outcome}:${it.note}:${it.lines.size}:${it.summary}" }
        if (!force && sig == lastTimelineSig) return
        lastTimelineSig = sig
        timelineCount.text = "共 ${rows.size} 段"
        timelineList.removeAllViews()
        if (rows.isEmpty()) {
            val empty = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 42), Ui.dp(ctx, 18), Ui.dp(ctx, 42))
            }
            empty.addView(
                Ui.icon(ctx, Icons.CLOCK, 30, Ui.TEAL, 1.7f),
                LinearLayout.LayoutParams(Ui.dp(ctx, 30), Ui.dp(ctx, 30)).apply { gravity = Gravity.CENTER_HORIZONTAL }
            )
            empty.addView(Ui.text(ctx, "还没有本机记录", 19f, Ui.INK, bold = true, gravity = Gravity.CENTER).apply {
                Ui.margin(this, 0, 12, 0, 0, ctx)
            })
            empty.addView(Ui.text(ctx, "开始守护后，说过的话会按时间显示在这里。", 15.5f, Ui.MUTED, gravity = Gravity.CENTER, lineSpacing = 1.45f).apply {
                Ui.margin(this, 0, 6, 0, 0, ctx)
            })
            timelineList.addView(empty)
            return
        }
        for (row in rows) timelineList.addView(buildTimelineCard(row))
    }

    private fun buildTimelineCard(row: TimelineSegment): LinearLayout {
        val ctx = this
        val urgent = row.priority.equals("URGENT", true) || row.topic.equals("URGENT", true) || row.outcome == "sending_urgent"
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 11), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
            background = Ui.rounded(Ui.SURFACE, 17f, Ui.LINE, 1f, ctx)
            elevation = Ui.dpFloat(ctx, 1f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 9)
            }
        }
        val rail = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, Ui.dp(ctx, 4), 0, 0)
        }
        val dotWrap = FrameLayout(ctx).apply {
            background = Ui.oval(if (urgent) 0x1AB42318 else 0x1A0E6B5C, context = ctx)
        }
        val dot = View(ctx).apply { background = Ui.oval(if (urgent) Ui.RED else Ui.TEAL, context = ctx) }
        dotWrap.addView(dot, FrameLayout.LayoutParams(Ui.dp(ctx, 8), Ui.dp(ctx, 8), Gravity.CENTER))
        rail.addView(dotWrap, LinearLayout.LayoutParams(Ui.dp(ctx, 16), Ui.dp(ctx, 16)))
        val railLine = View(ctx).apply { setBackgroundColor(0x3D0E6B5C) }
        rail.addView(railLine, LinearLayout.LayoutParams(1, 0, 1f).apply { topMargin = Ui.dp(ctx, 5) })
        card.addView(rail, LinearLayout.LayoutParams(Ui.dp(ctx, 16), LinearLayout.LayoutParams.MATCH_PARENT))

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(ctx, 6) }
        }
        val meta = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        meta.addView(Ui.text(ctx, localHm(row.startedAt), 15f, Ui.TEAL_DEEP, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        meta.addView(Ui.text(ctx, "${mmss(row.startMs)} – ${mmss(row.endMs)}", 13f, 0xFF86928C.toInt()).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        body.addView(meta)

        if (row.lines.isEmpty()) {
            body.addView(Ui.text(ctx, "（本次未识别到文字）", 16f, Ui.MUTED).apply { Ui.margin(this, 0, 7, 0, 0, ctx) })
        } else {
            for (line in row.lines) {
                val lineRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                Ui.margin(lineRow, 0, 6, 0, 0, ctx)
                lineRow.addView(Ui.text(ctx, mmss((line.startMs - row.startMs).coerceAtLeast(0L)), 12.5f, 0xFF8B9791.toInt()).apply {
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 46), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = Ui.dp(ctx, 4)
                    }
                })
                lineRow.addView(Ui.text(ctx, line.text, 18f, 0xFF2F403A.toInt(), lineSpacing = 1.45f).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                body.addView(lineRow)
            }
        }

        val style = outcomeStyle(row.outcome, urgent)
        val chip = Ui.text(ctx, HumanText.outcomeLabel(row.outcome, urgent), 12.5f, style.first, bold = true, lineSpacing = 1.3f).apply {
            setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 5), Ui.dp(ctx, 8), Ui.dp(ctx, 5))
            background = Ui.rounded(style.second, 8f, context = ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        Ui.margin(chip, 0, 8, 0, 0, ctx)
        body.addView(chip)
        card.addView(body)
        return card
    }

    private fun isRunning(): Boolean = AppState.elderRunning || ElderService.running

    private fun refreshDynamicUi() {
        if (!ElderService.running && AppState.elderRunning && !GuardHandoff.resumePending) {
            AppState.elderRunning = false
            AppState.elderMode = ""
            AppState.elderStartedElapsed = 0L
            if (!AppState.elderStatus.startsWith("失败") && !AppState.elderStatus.startsWith("缺少") &&
                !AppState.elderStatus.startsWith("配置")
            ) {
                AppState.elderStatus = "已暂停"
            }
        }
        val cfg = Config.loadElder(this)
        val running = AppState.elderRunning
        applyGuardVisual(running)
        val chipText = if (running) "前台服务运行中 · 已显示常驻通知" else "开始守护后显示常驻通知"
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val missing = RealModeGate.missing(cfg, micGranted)
        val rawError = AppState.lastError.trim()
        val warnMessage = when {
            rawError.isNotEmpty() -> HumanText.error(rawError)
            !running && missing.any -> RealModeGate.summary(missing)
            else -> ""
        }
        val warnIsError = rawError.isNotEmpty()
        val titleText = if (running) "小安在听" else "小安在等你"
        val timeText = if (running) {
            val base = AppState.elderStartedElapsed
            "已守护 " + InboxUiLogic.formatDuration(if (base > 0L) SystemClock.elapsedRealtime() - base else 0L)
        } else "随时可以开始"
        val sig = listOf(running, chipText, warnMessage, warnIsError, titleText, timeText, if (running) "守护中" else "打给小安").joinToString("|")
        if (sig == lastDynSig) return
        lastDynSig = sig
        serviceChipText.text = chipText
        showWarning(warnMessage, error = warnIsError)
        homeTitle?.text = titleText
        guardTime.text = timeText
        refreshRecent()
    }

    private fun showWarning(message: String, error: Boolean) {
        if (message.isBlank()) {
            warningBox.visibility = View.GONE
            return
        }
        warningBox.visibility = View.VISIBLE
        warningText.text = message
        if (error) {
            warningBox.background = Ui.rounded(Ui.RED_SOFT, 12f, 0x33B42318, 1f, this)
            warningText.setTextColor(0xFF8B2B21.toInt())
            warningIcon.setTint(Ui.RED)
        } else {
            warningBox.background = Ui.rounded(Ui.AMBER_SOFT, 12f, 0x339A5B0A, 1f, this)
            warningText.setTextColor(0xFF74521F.toInt())
            warningIcon.setTint(0xFF74521F.toInt())
        }
    }

    private fun applyGuardVisual(on: Boolean) {
        val ctx = this
        if (guardVisualReady && lastGuardOn == on) return
        guardVisualReady = true
        lastGuardOn = on
        if (on) {
            guardCard.background = Ui.gradient(
                intArrayOf(0xFF0B5147.toInt(), 0xFF0E6B5C.toInt(), 0xFF168272.toInt()),
                22f, GradientDrawable.Orientation.TL_BR, context = ctx
            )
            guardCard.elevation = Ui.dpFloat(ctx, 5f)
            guardPill.background = Ui.rounded(0x29FFFFFF, 999f, context = ctx)
            guardPulse.background = Ui.oval(0xFFB7FFDF.toInt(), context = ctx)
            guardPillText.text = "安静守护中"
            guardPillText.setTextColor(Ui.WHITE)
            guardTime.setTextColor(0xB8FFFFFF.toInt())
            guardTitle.text = "您说，小安记着"
            guardTitle.setTextColor(Ui.WHITE)
            guardDesc.text = "像平常一样说话，\n不用操作手机。"
            guardDesc.setTextColor(0xCCFFFFFF.toInt())
            guardNoteIcon.setTint(0xBDFFFFFF.toInt())
            guardNoteText.setTextColor(0xBDFFFFFF.toInt())
            toggleBtn.text = "暂停守护"
            toggleBtn.setTextColor(Ui.TEAL_DEEP)
            toggleBtn.background = Ui.ripple(Ui.rounded(Ui.WHITE, 14f, context = ctx), 0x220E6B5C)
        } else {
            guardCard.background = Ui.rounded(Ui.SURFACE, 22f, Ui.LINE, 1f, ctx)
            guardCard.elevation = Ui.dpFloat(ctx, 2f)
            guardPill.background = Ui.rounded(0xFFEEF3EF.toInt(), 999f, context = ctx)
            guardPulse.background = Ui.oval(0xFF9AA7A1.toInt(), context = ctx)
            guardPillText.text = "守护已暂停"
            guardPillText.setTextColor(0xFF4D5D56.toInt())
            guardTime.setTextColor(Ui.MUTED_2)
            guardTitle.text = "点一下，开始守护"
            guardTitle.setTextColor(Ui.INK)
            guardDesc.text = "进入老人端会自动开启守护，\n也可以随时暂停。"
            guardDesc.setTextColor(0xFF5A6862.toInt())
            guardNoteIcon.setTint(0xFF67756F.toInt())
            guardNoteText.setTextColor(0xFF67756F.toInt())
            toggleBtn.text = "开始守护"
            toggleBtn.setTextColor(Ui.WHITE)
            toggleBtn.background = Ui.ripple(Ui.rounded(Ui.TEAL, 14f, context = ctx), 0x33FFFFFF)
        }
    }

    private fun refreshRecent() {
        val rows = try { db.recentSegments(2) } catch (_: Exception) { emptyList() }
        val sig = rows.joinToString("|") { "${it.eventId}:${it.outcome}:${it.note}:${it.lines.size}" }
        if (sig == recentSig) return
        recentSig = sig
        recentContainer.removeAllViews()
        recentContainer.visibility = if (activeTab == TAB_GUARD) View.VISIBLE else View.GONE
        if (rows.isEmpty()) {
            recentContainer.addView(Ui.text(this, "还没有本机记录。开始守护后，说的话会保存在这台手机。", 15.5f, Ui.MUTED, lineSpacing = 1.45f).apply {
                setPadding(0, Ui.dp(this@ElderActivity, 8), 0, Ui.dp(this@ElderActivity, 8))
            })
            return
        }
        for (row in rows) recentContainer.addView(buildRecentRow(row))
        recentContainer.visibility = if (activeTab == TAB_GUARD) View.VISIBLE else View.GONE
    }

    private fun buildRecentRow(row: TimelineSegment): LinearLayout {
        val ctx = this
        val urgent = row.priority.equals("URGENT", true) || row.topic.equals("URGENT", true) || row.outcome == "sending_urgent"
        val line = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 9), Ui.dp(ctx, 10), Ui.dp(ctx, 9))
            background = Ui.rounded(Ui.SURFACE, 13f, Ui.LINE, 1f, ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 7)
            }
        }
        line.addView(Ui.text(ctx, localHm(row.startedAt), 13f, Ui.TEAL, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 46), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 2)
            }
        })
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val fullText = if (row.lines.isEmpty()) "（本次未识别到文字）" else row.lines.joinToString("") { it.text }
        body.addView(Ui.text(ctx, fullText, 17f, 0xFF33443E.toInt(), lineSpacing = 1.4f).apply {
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val style = outcomeStyle(row.outcome, urgent)
        body.addView(Ui.text(ctx, HumanText.outcomeLabel(row.outcome, urgent), 13f, style.first, bold = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            Ui.margin(this, 0, 4, 0, 0, ctx)
        })
        line.addView(body)
        return line
    }

    private fun outcomeStyle(outcome: String, urgent: Boolean = false): Pair<Int, Int> = when {
        outcome.startsWith("sent_created") || outcome.startsWith("sent_resolved") ||
            outcome.startsWith("sent_revoked") || outcome == "sent_duplicate" ->
            if (urgent) Ui.RED to Ui.RED_SOFT else Ui.TEAL_DEEP to Ui.TEAL_SOFT
        outcome == "local_blocked" || outcome == "local_blocked_no_reminder" ||
            outcome == "model_failed" || outcome == "send_failed_retrying" ->
            Ui.RED to Ui.RED_SOFT
        outcome == "pending_window" || outcome.startsWith("sending") ||
            outcome == "processing_close" || outcome == "queued_after_create" ->
            Ui.AMBER to Ui.AMBER_SOFT
        else -> 0xFF61706A.toInt() to 0xFFF2EEE5.toInt()
    }

    private fun outcomeLabel(outcome: String): String = HumanText.outcomeLabel(outcome, false)

    /** 老人端默认开启守护：首次进入自动开始采集，不需要手动操作。 */
    private fun autoStartGuardOnEntry() {
        if (isRunning() || GuardHandoff.armed || GuardHandoff.resumePending) return
        val cfg = Config.loadElder(this)
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val missing = RealModeGate.missing(cfg, micGranted)
        if (missing.config.isNotEmpty()) {
            val summary = RealModeGate.summary(missing)
            AppState.lastError = summary
            AppState.elderStatus = "配置或权限未完成"
            AppState.elderRunning = false
            askErrorText = summary
            lastAskSig = ""
            refreshDynamicUi()
            refreshAskUi()
            return
        }
        if (missing.mic) {
            pendingStart = true
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startGuardService()
    }

    private fun toggleGuard() {
        if (isRunning()) {
            ElderService.requestStop(this)
            return
        }
        val cfg = Config.loadElder(this)
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val missing = RealModeGate.missing(cfg, micGranted)
        if (missing.config.isNotEmpty()) {
            AppState.lastError = ""
            showWarning(RealModeGate.summary(missing), error = false)
            android.app.AlertDialog.Builder(this)
                .setTitle("守护尚未连接")
                .setMessage(RealModeGate.summary(missing))
                .setPositiveButton("开发设置") { _, _ -> selectTab(TAB_SETTINGS) }
                .setNegativeButton("取消", null).show()
            return
        }
        if (missing.mic) {
            pendingStart = true
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startGuardService()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            val wasPending = pendingStart
            pendingStart = false
            if (!wasPending) return
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (askErrorText.contains("麦克风")) askErrorText = ""
                startGuardService()
            } else {
                AppState.lastError = "缺少麦克风权限，无法真实采集"
                AppState.elderStatus = "缺少麦克风权限"
                AppState.elderRunning = false
                askErrorText = "需要允许麦克风权限，才能开启守护和问小安。"
                lastAskSig = ""
                refreshDynamicUi()
                refreshAskUi()
                Toast.makeText(this, "未授予麦克风权限，无法开始真实守护", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startGuardService() {
        try {
            ContextCompat.startForegroundService(
                this, Intent(this, ElderService::class.java).setAction(ElderService.ACTION_START)
            )
        } catch (e: Exception) {
            AppState.lastError = "启动前台服务失败：${e.message?.take(80)}"
            AppState.elderStatus = "启动失败"
            if (::heroCard.isInitialized) {
                askErrorText = "守护服务启动失败，请稍后再试。"
                lastAskSig = ""
                refreshAskUi()
            }
            refreshDynamicUi()
        }
    }

    private fun switchRole() {
        cancelAskInternal()
        GuardHandoff.disarm()
        if (AppState.elderRunning || ElderService.running) ElderService.requestStop(this)
        Notifications.cancelAllReminders(this)
        AppState.elderLastReport = "尚未上报"
        AppState.lastError = ""
        AppState.elderLastReminderId = ""
        AppState.elderStartedElapsed = 0L
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        )
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 记录/设置页系统返回先回守护页，不停止正在运行的服务；守护页返回才回角色入口并清服务/通知。
        if (activeTab != TAB_ACTIVE) {
            selectTab(TAB_ACTIVE)
        } else {
            switchRole()
        }
    }

    override fun onResume() {
        super.onResume()
        lastDynSig = ""
        lastActiveSig = ""
        refreshDynamicUi()
        if (activeTab == TAB_TIMELINE) refreshTimeline(force = true)
        if (activeTab == TAB_ACTIVE) refreshActivePageUi()
        mainHandler.removeCallbacks(ticker)
        mainHandler.post(ticker)
        if (!autoStartTried) {
            // 进入老人端默认自动开启守护，不需要老人手动点“开始守护”。
            autoStartTried = true
            autoStartGuardOnEntry()
            lastAskSig = ""
            refreshActivePageUi()
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onStop() {
        if (::heroCard.isInitialized) {
            if (askState == AskState.OPERATING && !isFinishing) {
                // 小安正在其他应用里操作屏幕（例如系统设置）：保留本轮状态，操作结束后自动收尾；
                // 守护在开始操作前已经恢复，无需在后台再次启动前台服务。
            } else {
                cancelAskInternal()
                if (isFinishing) GuardHandoff.disarm()
                else if (GuardHandoff.armed) GuardHandoff.resumeIfArmed(applicationContext)
            }
        }
        super.onStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(ticker)
        try { voice?.shutdown() } catch (_: Exception) {}
        voice = null
        try { db.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun parseUtc(iso: String): Date? {
        if (iso.isBlank()) return null
        return try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(iso)
        } catch (_: Exception) {
            null
        }
    }

    private fun localHm(iso: String): String =
        parseUtc(iso)?.let { SimpleDateFormat("HH:mm", Locale.getDefault()).format(it) } ?: "--:--"

    private fun dayLabel(): String =
        "今天 · " + SimpleDateFormat("M 月 d 日", Locale.CHINA).format(Date())

    private fun mmss(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", s / 60L, s % 60L)
    }
}
