package com.xiaoan.v2

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 家庭提醒、家人协助与子女设置。 */
class ChildActivity : Activity() {
    companion object {
        private const val REQ_NOTIF = 301
        private const val AUTO_REFRESH_MS = 2000L
    }

    private lateinit var scrollView: ScrollView
    private lateinit var connDot: View
    private lateinit var connTitle: TextView
    private lateinit var connSub: TextView
    private lateinit var retryLink: TextView
    private lateinit var urgentBanner: LinearLayout
    private lateinit var weeklyToggle: TextView
    private lateinit var weeklyText: TextView
    private lateinit var actionErrorView: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var filterAll: TextView
    private lateinit var filterOpen: TextView
    private lateinit var filterFollowed: TextView
    private lateinit var toolStartStop: TextView
    private lateinit var toolNotify: TextView
    private lateinit var settings: LinearLayout
    private lateinit var feed: LinearLayout
    private lateinit var connection: LinearLayout
    private lateinit var refreshButton: TextView
    private val cardViews = HashMap<String, View>()

    private var items: List<InboxItem> = emptyList()
    private var currentFilter = InboxUiLogic.FILTER_ALL
    private var uiError = ""
    private var lastSuccessAt = ""
    private var hasLoadedOnce = false
    private var actionError = ""
    private var clearActionErrorOnRefresh = false
    private var highlightId: String? = null
    private var pendingFocusId: String? = null
    private var expandedId: String? = null
    private val pendingFollowIds = HashSet<String>()
    private var lastRenderSig = ""
    private val refreshing = AtomicBoolean(false)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var active = false
    private var pendingStart = false
    private var lastAutoRefresh = 0L
    private var lastToolRunning: Boolean? = null
    private var lastNotifVisible: Boolean? = null
    private val uiTicker = object : Runnable {
        override fun run() {
            if (!active) return
            updateConnectionStrip()
            updateTools()
            val now = SystemClock.elapsedRealtime()
            if (now - lastAutoRefresh >= AUTO_REFRESH_MS) {
                lastAutoRefresh = now
                refreshInbox(auto = true)
            }
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.lightBars(this, 0xFFF7FAF8.toInt(), 0xFFEFF4F2.toInt())
        val ctx = this
        pendingFocusId = intent.getStringExtra(Notifications.EXTRA_FOCUS_ITEM_ID)
        val root=FrameLayout(this).apply { setBackgroundColor(AnbanPanels.paper) }
        feed=AnbanPanels.column(ctx)
        root.addView(feed)
        scrollView = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 22), Ui.dp(ctx, 20), Ui.dp(ctx, 24))
        }

        // 接收状态条
        val conn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 11), Ui.dp(ctx, 9), Ui.dp(ctx, 11), Ui.dp(ctx, 9))
            background = Ui.rounded(0xB3FFFFFF.toInt(), 14f, 0x141C2A27, 1f, ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 10)
            }
        }
        connDot = View(ctx)
        conn.addView(connDot, LinearLayout.LayoutParams(Ui.dp(ctx, 7), Ui.dp(ctx, 7)).apply {
            marginStart = Ui.dp(ctx, 3)
            marginEnd = Ui.dp(ctx, 9)
        })
        val ccol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        connTitle = Ui.text(ctx, "接收未开启", 12.5f, 0xFF2E4B40.toInt(), bold = true)
        connSub = Ui.text(ctx, "", 11.5f, 0xFF6B7A74.toInt(), lineSpacing = 1.35f)
        Ui.margin(connSub, 0, 2, 0, 0, ctx)
        ccol.addView(connTitle)
        ccol.addView(connSub)
        conn.addView(ccol)
        retryLink = Ui.text(ctx, "重试", 12.5f, Ui.TEAL_DEEP, bold = true, gravity = Gravity.CENTER).apply {
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            isClickable = true
            isFocusable = true
            minimumHeight = Ui.dp(ctx, 48)
            setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 8), Ui.dp(ctx, 8), Ui.dp(ctx, 8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { refreshInbox(auto = false) }
        }
        conn.addView(retryLink)
        connection=conn

        // 紧急待处理提示先于主动服务入口显示（不受当前筛选影响）
        urgentBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 9), Ui.dp(ctx, 6), Ui.dp(ctx, 9))
            background = Ui.rounded(Ui.RED_SOFT, 12f, 0x47B42318, 1f, ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 10)
            }
            visibility = View.GONE
        }
        urgentBanner.addView(
            Ui.icon(ctx, Icons.ALERT, 15, Ui.RED, 1.7f),
            LinearLayout.LayoutParams(Ui.dp(ctx, 15), Ui.dp(ctx, 15)).apply { marginEnd = Ui.dp(ctx, 7) }
        )
        urgentBanner.addView(Ui.text(ctx, "有紧急待跟进提醒，请立即联系确认。", 12.5f, 0xFF8B2B21.toInt(), bold = true, lineSpacing = 1.35f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val jump = Ui.text(ctx, "查看", 12.5f, Ui.RED, bold = true, gravity = Gravity.CENTER).apply {
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            isClickable = true
            isFocusable = true
            minimumHeight = Ui.dp(ctx, 48)
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                currentFilter = InboxUiLogic.FILTER_ALL
                highlightId = null
                expandedId = null
                renderList(preserveScroll = false, force = true)
                val target = InboxUiLogic.visible(items, InboxUiLogic.FILTER_ALL)
                    .firstOrNull { InboxUiLogic.isUrgent(it) && it.status == "OPEN" }
                if (target != null) scrollToCard(target.id) else scrollView.post { scrollView.scrollTo(0, 0) }
            }
        }
        urgentBanner.addView(jump)
        content.addView(urgentBanner)
        weeklyText = Ui.text(ctx, "", 15f, Ui.TEAL_DEEP, lineSpacing = 1.45f).apply {
            visibility = View.GONE
            Ui.margin(this, 0, 0, 0, 14, ctx)
        }
        weeklyToggle = Ui.text(ctx, "家庭关怀周报 · 查看近 7 天", 15f, Ui.TEAL_DEEP, bold = true).apply {
            visibility = View.GONE
            setPadding(0, Ui.dp(ctx, 15), 0, Ui.dp(ctx, 15))
            setOnClickListener {
                val expand = weeklyText.visibility != View.VISIBLE
                weeklyText.visibility = if (expand) View.VISIBLE else View.GONE
                text = if (expand) "家庭关怀周报 · 收起" else "家庭关怀周报 · 查看近 7 天"
            }
        }
        content.addView(weeklyToggle)
        content.addView(weeklyText)

        // 子女首页聚焦家庭提醒；保留小安协助入口，去掉决定事项卡片。
        content.addView(buildChildDelegateSection())
        content.addView(buildFamilyHeading())
        content.addView(connection)

        // 三档筛选（仅作用于家庭提醒；不把提醒搬入委托或决定区）
        val filters = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 12)
            }
        }
        filterAll = buildFilterPill("全部", InboxUiLogic.FILTER_ALL)
        filterOpen = buildFilterPill("待跟进", InboxUiLogic.FILTER_OPEN)
        filterFollowed = buildFilterPill("已跟进", InboxUiLogic.FILTER_FOLLOWED)
        listOf(filterAll,filterOpen,filterFollowed).forEachIndexed { i, pill ->
            filters.addView(pill,LinearLayout.LayoutParams(0,-2,1f).apply {
                if(i>0) marginStart=Ui.dp(ctx,8)
            })
        }
        content.addView(filters)

        actionErrorView = Ui.text(ctx, "", 12.5f, Ui.RED, bold = true, lineSpacing = 1.35f).apply {
            setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 9), Ui.dp(ctx, 10), Ui.dp(ctx, 9))
            background = Ui.rounded(Ui.RED_SOFT, 12f, context = ctx)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 10)
            }
            visibility = View.GONE
        }
        content.addView(actionErrorView)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        content.addView(listContainer)

        scrollView.addView(
            content,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        feed.addView(scrollView,LinearLayout.LayoutParams(-1,0,1f))
        feed.addView(Ui.text(ctx,"⚙",26f,Ui.TEAL_DEEP,gravity=Gravity.CENTER).apply {
            background=Ui.ripple(Ui.rounded(Ui.WHITE,28f,Ui.LINE,1f,ctx),0x220E6B5C)
            contentDescription="设置"
            isFocusable=true
            setOnClickListener { openSettings() }
        },LinearLayout.LayoutParams(Ui.dp(ctx,56),Ui.dp(ctx,56)).apply {
            gravity=Gravity.END
            setMargins(0,Ui.dp(ctx,6),Ui.dp(ctx,20),Ui.dp(ctx,18))
        })
        AnbanPanels.safe(root)
        setContentView(root)
        if(savedInstanceState?.getBoolean("settings")==true) openSettings()
        styleFilterPills()
        updateTools()
        updateConnectionStrip()
    }

    private fun openSettings() {
        val ctx=this
        if(!::settings.isInitialized){
            toolStartStop=Ui.primaryButton(ctx,"开始接收",minHeightDp=54).apply { setOnClickListener { toggleReceiver() } }
            toolNotify=AnbanPanels.action(ctx,"通知设置") {
                if (!notificationEnabled() && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
                    requestNotificationPermission(false)
                } else {
                    try {
                        val intent=if(Build.VERSION.SDK_INT>=26)
                            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName)
                        else Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+packageName))
                        startActivity(intent)
                    } catch(_:android.content.ActivityNotFoundException) {
                        Toast.makeText(ctx,"请在系统设置中管理通知",Toast.LENGTH_SHORT).show()
                    }
                }
            }
            settings=AnbanPanels.settings(ctx,{closeSettings()}) {
                addView(AnbanPanels.group(ctx,"守护管理",Icons.BELL,toolStartStop))
                addView(toolNotify)
                addView(AnbanPanels.action(ctx,"切换角色"){switchRole()})
                if (!Config.demo) {
                    val form=ChildSettingsForm(ctx,onSaved={
                        closeSettings()
                        refreshInbox(auto=false)
                        updateConnectionStrip()
                    })
                    addView(AnbanPanels.group(ctx,"连接设置",Icons.SLIDERS,form.view))
                }
            }
            (feed.parent as FrameLayout).addView(settings)
        }
        feed.visibility=View.GONE
        settings.visibility=View.VISIBLE
        settings.requestFocus()
        updateTools()
    }

    private fun closeSettings(){
        if(::settings.isInitialized) {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(settings.windowToken,0)
            settings.clearFocus()
            settings.visibility=View.GONE
        }
        feed.visibility=View.VISIBLE
    }

    override fun onSaveInstanceState(outState:Bundle){
        outState.putBoolean("settings",feed.visibility==View.GONE)
        super.onSaveInstanceState(outState)
    }

    private fun buildChildDelegateSection():LinearLayout {
        val ctx=this
        return LinearLayout(ctx).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx,18),Ui.dp(ctx,23),Ui.dp(ctx,16),Ui.dp(ctx,23))
            background=Ui.ripple(Ui.rounded(Ui.TEAL_DEEP,23f,context=ctx),0x25FFFFFF)
            isFocusable=true
            contentDescription="请小安帮忙，提出需求"
            addView(AnbanPanels.column(ctx).apply {
                addView(Ui.text(ctx,"请小安帮忙",23f,Ui.WHITE,true))
                addView(Ui.text(ctx,"说说希望家人得到什么帮助",15f,0xFFCDF1DF.toInt()).apply{Ui.margin(this,0,6,0,0,ctx)})
            },LinearLayout.LayoutParams(0,-2,1f))
            addView(Ui.text(ctx,"›",32f,Ui.WHITE,true,gravity=Gravity.CENTER).apply {
                background=Ui.oval(0x28FFFFFF,context=ctx)
            },LinearLayout.LayoutParams(Ui.dp(ctx,52),Ui.dp(ctx,52)).apply{marginStart=Ui.dp(ctx,8)})
            setOnClickListener { startActivity(Intent(ctx,AssistActivity::class.java)) }
        }
    }

    private fun buildFamilyHeading():LinearLayout {
        val ctx=this
        return LinearLayout(ctx).apply {
            gravity=Gravity.CENTER_VERTICAL
            Ui.margin(this,0,22,0,10,ctx)
            addView(Ui.text(ctx,"家庭提醒",24f,Ui.INK,true),LinearLayout.LayoutParams(0,-2,1f))
            refreshButton=Ui.text(ctx,"刷新",16f,Ui.TEAL_DEEP,true,gravity=Gravity.CENTER).apply {
                minimumHeight=Ui.dp(ctx,48)
                minimumWidth=Ui.dp(ctx,72)
                background=Ui.ripple(Ui.rounded(Ui.TEAL_SOFT,24f,context=ctx),0x220E6B5C)
                contentDescription="刷新家庭提醒"
                isFocusable=true
                setOnClickListener {
                    if (!configured(Config.loadChild(ctx))) {
                        Toast.makeText(ctx,"尚未连接，请检查设置",Toast.LENGTH_SHORT).show()
                    } else if (!refreshing.get()) {
                        refreshInbox(auto=false)
                        accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
                        contentDescription="正在刷新家庭提醒"
                        text="刷新中"
                    }
                }
            }
            addView(refreshButton,LinearLayout.LayoutParams(-2,-2))
        }
    }

    private fun buildFilterPill(label: String, filter: String): TextView =
        Ui.text(this, label, 13f, 0xFF66736D.toInt(), bold = true, gravity = Gravity.CENTER).apply {
            minimumHeight = Ui.dp(this@ChildActivity, 48)
            setPadding(Ui.dp(this@ChildActivity, 8), Ui.dp(this@ChildActivity, 10), Ui.dp(this@ChildActivity, 8), Ui.dp(this@ChildActivity, 10))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { setFilter(filter) }
        }

    private fun paintFilter(tv: TextView, active: Boolean) {
        tv.isSelected = active
        if (active) {
            tv.background = Ui.ripple(Ui.rounded(Ui.TEAL, 999f, context = this), 0x33FFFFFF)
            tv.setTextColor(Ui.WHITE)
        } else {
            tv.background = Ui.ripple(Ui.rounded(0x9EFFFFFF.toInt(), 999f, Ui.LINE, 1f, this), 0x140E6B5C)
            tv.setTextColor(0xFF66736D.toInt())
        }
    }

    private fun styleFilterPills() {
        paintFilter(filterAll, currentFilter == InboxUiLogic.FILTER_ALL)
        paintFilter(filterOpen, currentFilter == InboxUiLogic.FILTER_OPEN)
        paintFilter(filterFollowed, currentFilter == InboxUiLogic.FILTER_FOLLOWED)
    }

    private fun setFilter(filter: String) {
        currentFilter = filter
        highlightId = null
        expandedId = null
        styleFilterPills()
        renderList(preserveScroll = false, force = true)
        // 切换时保留筛选条位置，避免跳回页首。
        scrollView.post {
            val row = filterAll.parent as View
            scrollView.scrollTo(0, (row.top - Ui.dp(this, 8)).coerceAtLeast(0))
        }
    }

    private fun notificationEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(this).areNotificationsEnabled()
    }

    private fun updateTools() {
        if (!::toolStartStop.isInitialized) return
        val receiving=AppState.childRunning || ChildService.running
        val allowed=notificationEnabled()
        if(lastToolRunning!=receiving){
            lastToolRunning=receiving
            toolStartStop.text=if(receiving) "暂停接收提醒" else "开始接收提醒"
        }
        if(lastNotifVisible!=allowed){
            lastNotifVisible=allowed
            toolNotify.text=if(allowed) "通知设置 · 已开启" else "通知设置 · 未开启"
        }
    }

    private fun updateConnectionStrip() {
        if (!::connTitle.isInitialized || !::connection.isInitialized) return
        val ctx = this
        val cfg = Config.loadChild(ctx)
        val cfgMissing = !configured(cfg)
        // 首页只在连接异常时显示操作提示。未配置时由列表空态说明。
        val show = !cfgMissing && (authRejected || uiError.isNotBlank())
        connection.visibility=if(show) View.VISIBLE else View.GONE
        if(!show) return
        if(authRejected){
            connTitle.text="无法访问家庭提醒"
            connSub.text="请检查接收权限"
            connDot.background=Ui.oval(0xFFB54708.toInt(), context=ctx)
            retryLink.visibility=View.GONE
            return
        }
        connTitle.text=if(hasLoadedOnce) "连接中断 · 保留上次提醒" else "暂时无法连接"
        connSub.text=if (hasLoadedOnce) "最近更新 $lastSuccessAt · 正在重连" else "正在重新连接"
        connDot.background=Ui.oval(0xFFB54708.toInt(),context=ctx)
        retryLink.visibility=View.VISIBLE
    }

    private fun requestNotificationPermission(startAfter: Boolean) {
        pendingStart = startAfter
        if (notificationEnabled()) {
            updateTools()
            if (startAfter) startReceiverService()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        } else {
            try {
                startActivity(
                    Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                )
            } catch (_: Exception) {
                Toast.makeText(this, "请在系统设置中允许通知", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIF) {
            val wasPending = pendingStart
            pendingStart = false
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "通知已开启", Toast.LENGTH_SHORT).show()
                if (wasPending) startReceiverService()
            } else {
                Toast.makeText(this, "未授予通知权限，无法显示新提醒", Toast.LENGTH_LONG).show()
            }
            updateTools()
        }
    }

    override fun onResume() {
        super.onResume()
        active = true
        val focus = pendingFocusId ?: intent.getStringExtra(Notifications.EXTRA_FOCUS_ITEM_ID)
        if (focus != null) {
            closeSettings()
            pendingFocusId = focus
            highlightId = focus
            currentFilter = InboxUiLogic.FILTER_ALL
            expandedId = null
            styleFilterPills()
            intent.removeExtra(Notifications.EXTRA_FOCUS_ITEM_ID)
        }
        updateTools()
        refreshInbox(auto = false)
        renderList(preserveScroll = true)
        updateConnectionStrip()
        lastAutoRefresh = SystemClock.elapsedRealtime()
        main.removeCallbacks(uiTicker)
        main.post(uiTicker)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val focus = intent.getStringExtra(Notifications.EXTRA_FOCUS_ITEM_ID)
        if (focus != null) {
            closeSettings()
            highlightId = focus
            pendingFocusId = focus
            currentFilter = InboxUiLogic.FILTER_ALL
            expandedId = null
            styleFilterPills()
            intent.removeExtra(Notifications.EXTRA_FOCUS_ITEM_ID)
            refreshInbox(auto = false)
        }
    }

    override fun onPause() {
        active = false
        main.removeCallbacks(uiTicker)
        super.onPause()
    }

    override fun onDestroy() {
        active = false
        main.removeCallbacks(uiTicker)
        io.shutdownNow()
        super.onDestroy()
    }

    private fun toggleReceiver() {
        if (AppState.childRunning || ChildService.running) {
            ChildService.requestStop(this)
            Toast.makeText(this, "正在停止后台接收并清理通知…", Toast.LENGTH_SHORT).show()
            return
        }
        val config = Config.loadChild(this)
        try {
            Net.baseUrl(config)
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "服务端地址无效", Toast.LENGTH_LONG).show()
            return
        }
        if (config.familyToken.isBlank()) {
            Toast.makeText(this, "请先在下方完成连接设置", Toast.LENGTH_LONG).show()
            openSettings()
            return
        }
        if (!notificationEnabled()) {
            requestNotificationPermission(true)
            return
        }
        startReceiverService()
    }

    private fun startReceiverService() {
        try {
            ContextCompat.startForegroundService(
                this, Intent(this, ChildService::class.java).setAction(ChildService.ACTION_START)
            )
            Toast.makeText(this, "正在开启后台接收…", Toast.LENGTH_SHORT).show()
            lastAutoRefresh = 0L
        } catch (e: Exception) {
            actionError = "启动后台接收失败：${e.message?.take(60)}"
            renderList(preserveScroll = true, force = true)
            Toast.makeText(this, "启动后台接收失败", Toast.LENGTH_LONG).show()
        }
    }

    private fun switchRole() {
        if (AppState.childRunning || ChildService.running) ChildService.requestStop(this)
        Notifications.cancelAllReminders(this)
        AppState.childRunning = false
        AppState.childStatus = "已停止"
        AppState.childLastStatus = "尚未刷新"
        AppState.childWsConnected = false
        AppState.childHasError = false
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        )
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (feed.visibility==View.GONE) closeSettings() else switchRole()
    }

    private var authRejected = false
    private var lastConfig: AppConfig? = null

    private fun configured(cfg: AppConfig) =
        cfg.familyToken.isNotBlank() && runCatching { Net.baseUrl(cfg) }.isSuccess

    private fun showWeekly(report: String) {
        if (weeklyText.text.toString() != report) weeklyText.text = report
        weeklyToggle.visibility = if (report.isBlank()) View.GONE else View.VISIBLE
        if (report.isBlank()) {
            weeklyText.visibility = View.GONE
            weeklyToggle.text = "家庭关怀周报 · 查看近 7 天"
        }
    }

    private fun clearInbox() {
        showWeekly("")
        items = emptyList()
        expandedId = null
        highlightId = null
        pendingFocusId = null
        lastSuccessAt = ""
        hasLoadedOnce = false
        actionError = ""
        clearActionErrorOnRefresh = false
        pendingFollowIds.clear()
    }

    private fun rejectAccess() {
        clearInbox()
        authRejected = true
        uiError = "请核对子女端权限"
        Notifications.cancelAllReminders(this)
        renderList(preserveScroll = true, force = true)
        updateConnectionStrip()
    }

    private fun refreshInbox(auto: Boolean) {
        val config = Config.loadChild(this)
        if (config != lastConfig) {
            if (lastConfig != null) clearInbox()
            lastConfig = config
            authRejected = false
            uiError = ""
            renderList(preserveScroll = true, force = true)
        }
        if (!configured(config) || (authRejected && auto)) return
        if (!refreshing.compareAndSet(false, true)) return
        io.execute {
            try {
                val fetched = Net.getFamilyOverview(config)
                main.post {
                    refreshing.set(false)
                    if (refreshButton.text != "刷新") {
                        refreshButton.text="刷新"
                        refreshButton.contentDescription="刷新家庭提醒"
                    }
                    if (!active || isFinishing || isDestroyed) return@post
                    if (config != lastConfig) return@post
                    authRejected = false
                    items = fetched.items
                    showWeekly(fetched.weekly)
                    hasLoadedOnce = true
                    uiError = ""
                    lastSuccessAt = clockNow()
                    AppState.childLastStatus = "在线 · 最近更新 $lastSuccessAt · 共 ${items.size} 条"
                    if (clearActionErrorOnRefresh) {
                        actionError = ""
                        clearActionErrorOnRefresh = false
                    }
                    renderList(preserveScroll = true, force = false)
                    updateConnectionStrip()
                    val focus = pendingFocusId
                    if (focus != null) {
                        scrollToCard(focus)
                        pendingFocusId = null
                    }
                }
            } catch (e: Exception) {
                main.post {
                    refreshing.set(false)
                    if (refreshButton.text != "刷新") {
                        refreshButton.text="刷新"
                        refreshButton.contentDescription="刷新家庭提醒"
                    }
                    if (!active || isFinishing || isDestroyed) return@post
                    if (config != lastConfig) return@post
                    if (e is HttpOpException && (e.code == 401 || e.code == 403)) {
                        rejectAccess()
                        return@post
                    }
                    uiError = "暂时无法连接"
                    AppState.childLastStatus = "刷新失败：$uiError（已保留上次列表）"
                    renderList(preserveScroll = true, force = false)
                    updateConnectionStrip()
                }
            }
        }
    }

    private fun renderList(preserveScroll: Boolean, force: Boolean = false) {
        if (!::listContainer.isInitialized) return
        styleFilterPills()
        val visible = InboxUiLogic.visible(items, currentFilter)
        expandedId = InboxUiLogic.retainExpanded(expandedId, visible)
        val showBanner = InboxUiLogic.hasOpenUrgent(items)
        urgentBanner.visibility = if (showBanner) View.VISIBLE else View.GONE
        actionErrorView.visibility = if (actionError.isNotBlank()) View.VISIBLE else View.GONE
        actionErrorView.text = actionError
        val sig = buildString {
            append(hasLoadedOnce).append('|').append(authRejected).append('|')
            append(currentFilter).append('|').append(uiError).append('|').append(actionError).append('|')
            append(showBanner).append('|').append(highlightId).append('|').append(expandedId ?: "")
            for (it in visible) {
                append(';').append(it.id).append(',').append(it.status).append(',').append(it.summary)
                    .append(',').append(it.priority).append(',').append(it.category)
                    .append(',').append(it.createdAt).append(',').append(pendingFollowIds.contains(it.id))
            }
        }
        if (!force && sig == lastRenderSig) return
        lastRenderSig = sig
        val prevY = scrollView.scrollY
        cardViews.clear()
        listContainer.removeAllViews()
        if (visible.isEmpty()) {
            listContainer.addView(buildEmptyState(currentFilter, items.size))
        } else {
            for (item in visible) {
                val card = buildCard(item)
                cardViews[item.id] = card
                listContainer.addView(card)
            }
        }
        if (preserveScroll) {
            scrollView.post {
                val maxY = ((scrollView.getChildAt(0)?.height ?: 0) - scrollView.height).coerceAtLeast(0)
                scrollView.scrollTo(0, prevY.coerceIn(0, maxY))
            }
        }
    }

    private fun buildEmptyState(filter: String, total: Int): LinearLayout {
        val ctx = this
        val copy = ChildInboxPresentation.message(
            configured = lastConfig?.let(::configured) == true, denied = authRejected,
            failed = uiError.isNotBlank(), loaded = hasLoadedOnce, filter = filter, total = total
        )
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 46), Ui.dp(ctx, 14), Ui.dp(ctx, 32))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val art = FrameLayout(ctx).apply { background = Ui.oval(Ui.TEAL_SOFT, context = ctx) }
        art.addView(
            Ui.icon(ctx, Icons.BELL_DOT, 36, Ui.TEAL_DEEP, 1.8f),
            FrameLayout.LayoutParams(Ui.dp(ctx, 36), Ui.dp(ctx, 36), Gravity.CENTER)
        )
        box.addView(art, LinearLayout.LayoutParams(Ui.dp(ctx, 88), Ui.dp(ctx, 88)))
        box.addView(Ui.text(ctx, copy.title, 19f, Ui.INK, bold = true, gravity = Gravity.CENTER).apply {
            Ui.margin(this, 0, 22, 0, 0, ctx)
        })
        if (lastConfig?.let(::configured)==true) box.addView(Ui.text(ctx, copy.desc, 14f, 0xFF71807A.toInt(), gravity = Gravity.CENTER, lineSpacing = 1.55f).apply {
            Ui.margin(this, 0, 8, 0, 0, ctx)
        })
        return box
    }

    private fun buildCard(item: InboxItem): LinearLayout {
        val ctx = this
        val urgent = InboxUiLogic.isUrgent(item)
        val open = item.status == "OPEN"
        val pending = pendingFollowIds.contains(item.id)
        val allowFollow = !pending && uiError.isBlank() && hasLoadedOnce
        val highlighted = highlightId == item.id
        val bg = when {
            highlighted -> Ui.rounded(if (urgent) 0xFFFFF9F8.toInt() else 0xFFFFFFFF.toInt(), 20f, Ui.TEAL, 2f, ctx)
            urgent -> Ui.gradient(
                intArrayOf(0xFFFFF9F8.toInt(), 0xFFFFFDFC.toInt()), 20f,
                GradientDrawable.Orientation.TOP_BOTTOM, strokeColor = 0x47B42318, strokeDp = 1f, context = ctx
            )
            !open -> Ui.rounded(0xFFF8FAF9.toInt(), 20f, Ui.LINE, 1f, ctx)
            else -> Ui.rounded(0xFFFFFFFF.toInt(), 20f, Ui.LINE, 1f, ctx)
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 15), Ui.dp(ctx, 14), Ui.dp(ctx, 15), Ui.dp(ctx, 14))
            background = bg
            elevation = if (open) Ui.dpFloat(ctx, 2f) else 0f
            alpha = if (open) 1f else 0.9f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(ctx, 11)
            }
        }

        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val badge = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 8), Ui.dp(ctx, 4))
            background = Ui.rounded(if (urgent) Ui.RED else Ui.AMBER_SOFT, 999f, context = ctx)
        }
        badge.addView(
            Ui.icon(ctx, if (urgent) Icons.ALERT else Icons.WRENCH, 11, if (urgent) Ui.WHITE else Ui.AMBER, 1.7f),
            LinearLayout.LayoutParams(Ui.dp(ctx, 11), Ui.dp(ctx, 11)).apply { marginEnd = Ui.dp(ctx, 4) }
        )
        badge.addView(Ui.text(ctx, InboxUiLogic.badgeLabel(item), 11.5f, if (urgent) Ui.WHITE else Ui.AMBER, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        top.addView(badge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        top.addView(Space(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(Ui.text(ctx, InboxUiLogic.statusLabel(item.status), 12f, if (open) Ui.AMBER else Ui.TEAL_DEEP, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        card.addView(top)

        card.addView(Ui.text(
            ctx,
            item.summary.ifBlank { "（无摘要）" },
            18f,
            when {
                urgent -> 0xFF6E1B13.toInt()
                !open -> 0xFF5D6A65.toInt()
                else -> 0xFF20312B.toInt()
            },
            bold = true, lineSpacing = 1.45f
        ).apply { Ui.margin(this, 0, 12, 0, 10, ctx) })

        card.addView(Ui.text(
            ctx,
            "${InboxUiLogic.categoryLabel(item.category)} · ${formatCreatedAt(item.createdAt)}",
            12f, 0xFF7C8983.toInt(), lineSpacing = 1.4f
        ))

        if (urgent) {
            val tip = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 9), Ui.dp(ctx, 10), Ui.dp(ctx, 9))
                background = Ui.rounded(0xFFFDEBEA.toInt(), 12f, context = ctx)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = Ui.dp(ctx, 10)
                }
            }
            tip.addView(
                Ui.icon(ctx, Icons.ALERT, 14, 0xFF8B2B21.toInt(), 1.7f),
                LinearLayout.LayoutParams(Ui.dp(ctx, 14), Ui.dp(ctx, 14)).apply {
                    topMargin = Ui.dp(ctx, 1)
                    marginEnd = Ui.dp(ctx, 7)
                }
            )
            tip.addView(Ui.text(ctx, "可能的安全求助，请立即联系确认；情况紧急请拨打 120。小安不做医疗诊断。", 12.5f, 0xFF8B2B21.toInt(), lineSpacing = 1.45f).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            card.addView(tip)
        }

        val expanded = expandedId == item.id
        if (expanded) {
            // 按当前 ID 展开：仅显示接口已有字段；没有更多字段时不编造详情
            val details = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(ctx, 11), Ui.dp(ctx, 10), Ui.dp(ctx, 11), Ui.dp(ctx, 10))
                background = Ui.rounded(Ui.SURFACE_2, 13f, Ui.LINE, 1f, ctx)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = Ui.dp(ctx, 10)
                }
            }
            val fields = InboxUiLogic.detailFields(item).map {
                if (it.label == "时间") it.copy(value = formatCreatedAt(item.createdAt)) else it
            }
            if (fields.isEmpty()) {
                details.addView(Ui.text(ctx, InboxUiLogic.NO_MORE_FIELDS_NOTE, 13f, 0xFF6B7A74.toInt(), lineSpacing = 1.4f))
            } else {
                for (f in fields) {
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = if (f == fields.first()) 0 else Ui.dp(ctx, 5)
                        }
                    }
                    row.addView(Ui.text(ctx, f.label, 12.5f, 0xFF7C8983.toInt()).apply {
                        layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 52), LinearLayout.LayoutParams.WRAP_CONTENT)
                    })
                    row.addView(Ui.text(ctx, f.value, 13.5f, 0xFF33443E.toInt(), lineSpacing = 1.4f).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    details.addView(row)
                }
            }
            card.addView(details)
            card.addView(Ui.text(ctx, InboxUiLogic.FOLLOW_UP_SCOPE_NOTE, 12.5f, 0xFF6B7A74.toInt(), lineSpacing = 1.4f).apply {
                Ui.margin(this, 0, 8, 0, 0, ctx)
            })
            if (open) {
                val btn = Ui.text(ctx, InboxUiLogic.followUpActionLabel(pending), 15f, Ui.WHITE, bold = true, gravity = Gravity.CENTER).apply {
                    minimumHeight = Ui.dp(ctx, 48)
                    setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12))
                    background = Ui.ripple(Ui.rounded(if (urgent) Ui.RED_DEEP else Ui.TEAL, 13f, context = ctx), 0x33FFFFFF)
                    isEnabled = allowFollow
                    isClickable = allowFollow
                    isFocusable = true
                    alpha = if (allowFollow) 1f else 0.6f
                    contentDescription = when {
                        pending -> "正在提交跟进"
                        !allowFollow -> "离线，暂时无法跟进"
                        else -> "标记为已跟进"
                    }
                    if (allowFollow) setOnClickListener { followUp(item.id) }
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = Ui.dp(ctx, 4)
                    }
                }
                card.addView(btn)
            } else {
                val done = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = Ui.dp(ctx, 4)
                    }
                }
                done.addView(
                    Ui.icon(ctx, Icons.CHECK, 13, 0xFF5F7068.toInt(), 1.8f),
                    LinearLayout.LayoutParams(Ui.dp(ctx, 13), Ui.dp(ctx, 13)).apply { marginEnd = Ui.dp(ctx, 5) }
                )
                done.addView(Ui.text(ctx, "已跟进 · 通知已取消，提醒仍保留", 12.5f, 0xFF5F7068.toInt(), bold = true, lineSpacing = 1.35f).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                card.addView(done)
            }
        }

        val toggle = Ui.text(ctx, if (expanded) "收起详情 ▴" else "展开详情 ▾", 13.5f, Ui.TEAL_DEEP, bold = true, gravity = Gravity.CENTER).apply {
            minimumHeight = Ui.dp(ctx, 48)
            setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10))
            background = Ui.ripple(Ui.rounded(0x00000000, 12f, context = ctx), 0x140E6B5C)
            isClickable = true
            isFocusable = true
            contentDescription = if (expanded) "收起提醒详情" else "展开提醒详情"
            setOnClickListener {
                expandedId = InboxUiLogic.toggleExpanded(expandedId, item.id)
                renderList(preserveScroll = true, force = true)
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, if (expanded) 6 else 4)
            }
        }
        card.addView(toggle)
        return card
    }

    private fun followUp(id: String) {
        if (uiError.isNotBlank() || !hasLoadedOnce || items.none { it.id == id && it.status == "OPEN" }) return
        val config = Config.loadChild(this)
        if (config != lastConfig || !configured(config) || !pendingFollowIds.add(id)) return
        actionError = ""
        clearActionErrorOnRefresh = false
        renderList(preserveScroll = true, force = true)
        io.execute {
            try {
                val result = Net.followUp(config, id)
                check(result.id == id && result.status == "FOLLOWED_UP")
                main.post {
                    if (config != lastConfig || isDestroyed || isFinishing) return@post
                    pendingFollowIds.remove(id)
                    if (!active) {
                        uiError = "待刷新确认"
                        return@post
                    }
                    Notifications.cancelReminder(this, id)
                    items = items.map { if (it.id == id) it.copy(status = "FOLLOWED_UP") else it }
                    renderList(preserveScroll = true, force = true)
                    actionError = ""
                    Toast.makeText(this, "已标记跟进", Toast.LENGTH_SHORT).show()
                    refreshInbox(auto = false)
                }
            } catch (e: Exception) {
                main.post {
                    if (config != lastConfig || isDestroyed || isFinishing) return@post
                    pendingFollowIds.remove(id)
                    if (!active) {
                        uiError = "待刷新确认"
                        return@post
                    }
                    if (e is HttpOpException && (e.code == 401 || e.code == 403)) {
                        rejectAccess()
                        return@post
                    }
                    if (e is HttpOpException && e.code == 404) {
                        items = items.filterNot { it.id == id }
                        Notifications.cancelReminder(this, id)
                        actionError = "该提醒已关闭或不存在，正在刷新列表…"
                        clearActionErrorOnRefresh = true
                        Toast.makeText(this, "该提醒已关闭或不存在", Toast.LENGTH_SHORT).show()
                        refreshInbox(auto = false)
                    } else {
                        uiError = "提交结果待确认"
                        actionError = "正在重新获取提醒，请核对跟进状态"
                        clearActionErrorOnRefresh = true
                        refreshInbox(auto = false)
                    }
                    renderList(preserveScroll = true, force = true)
                }
            }
        }
    }

    private fun scrollToCard(id: String) {
        val view = cardViews[id] ?: return
        scrollView.post {
            try {
                val r = android.graphics.Rect()
                view.getDrawingRect(r)
                scrollView.offsetDescendantRectToMyCoords(view, r)
                scrollView.scrollTo(0, (r.top - Ui.dp(this, 8)).coerceAtLeast(0))
            } catch (_: Exception) {
            }
        }
    }

    private fun formatCreatedAt(raw: String): String {
        if (raw.isBlank()) return "时间未知"
        return try {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val date: Date = parser.parse(raw) ?: return raw
            val now = Calendar.getInstance()
            val then = Calendar.getInstance().apply { time = date }
            val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
            val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
            val sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
            val yesterday = sameYear && now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR) == 1
            when {
                sameDay -> "今天 $hm"
                yesterday -> "昨天 $hm"
                sameYear -> "${then.get(Calendar.MONTH) + 1}月${then.get(Calendar.DAY_OF_MONTH)}日 $hm"
                else -> SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.getDefault()).format(date)
            }
        } catch (_: Exception) {
            raw
        }
    }

    private fun clockNow(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
}

