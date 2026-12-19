package com.xiaoan.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 屏幕操作：动作白名单解析、敏感操作拦截、运行态与无权限时的降级。 */
class ScreenPolicyTest {
    private fun snap(vararg elements: UiElement) = UiSnapshot(elements.toList(), "", "com.android.settings")

    private fun el(
        id: Int,
        text: String = "",
        desc: String = "",
        clickable: Boolean = false,
        editable: Boolean = false,
        password: Boolean = false
    ) = UiElement(id, text, desc, "TextView", clickable, editable, password, false)

    @Test
    fun parsesWhitelistedActionFromPlainOrFencedJson() {
        val tap = ScreenPolicy.parseAction("""{"action":"TAP","id":3,"say":"点无线网络"}""")
        assertNotNull(tap)
        assertEquals("TAP", tap!!.action)
        assertEquals(3, tap.id)
        assertEquals("点无线网络", tap.say)

        val open = ScreenPolicy.parseAction("```json\n{\"action\":\"open_settings\",\"setting\":\"wifi\",\"say\":\"打开无线网络\"}\n```")
        assertNotNull(open)
        assertEquals("OPEN_SETTINGS", open!!.action)
        assertEquals("WIFI", open.setting)

        assertNull(ScreenPolicy.parseAction("""{"action":"RUN_SHELL","cmd":"rm -rf /"}"""))
        assertNull(ScreenPolicy.parseAction("""{"action":"OPEN_URL","url":"http://x"}"""))
        assertNull(ScreenPolicy.parseAction("不是 JSON"))
    }

    @Test
    fun localOperateFallbackOnlyForPhoneOperationRequests() {
        for (q in listOf("帮我打开无线网络", "把声音调大一点", "打开蓝牙", "帮我调高亮度")) {
            assertTrue("应判为要求操作手机: $q", ScreenPolicy.looksOperable(q))
        }
        for (q in listOf("今天天气怎么样", "着火了", "帮我付款", "给我讲个故事", "怎么连接无线网络")) {
            assertFalse("不应判为操作手机: $q", ScreenPolicy.looksOperable(q))
        }
    }

    @Test
    fun onlyNonPaymentSensitiveGoalsAreRefusedAtStart() {
        // 密码、验证码、删除、卸载、安装等非付款敏感需求仍在开始前拒绝
        for (q in listOf("帮我输入支付密码", "把那个应用卸载", "帮我删除聊天记录", "帮我安装这个应用", "恢复出厂设置")) {
            assertTrue("应提前拒绝: $q", ScreenPolicy.isSensitiveGoal(q))
        }
        // 金钱、银行、付款类需求不在最开始拒绝：小安可以先帮老人打开页面/查找，到付款页面再交给老人
        for (q in listOf(
            "打开手机银行", "查一下银行卡余额", "帮我付款", "给孙子发个红包", "帮我买点东西",
            "打开支付宝", "交一下话费", "给钱包充值", "看看我的理财", "还信用卡", "扫码付一下", "打开钱包",
            "帮我转账100元给儿子"
        )) {
            assertFalse("不应在开始前拒绝金钱/银行类需求: $q", ScreenPolicy.isSensitiveGoal(q))
        }
        for (q in listOf("帮我打开蓝牙设置", "把声音调大一点", "打开无线网络设置")) {
            assertFalse("普通设置需求不应误拦: $q", ScreenPolicy.isSensitiveGoal(q))
        }

        // 未开无障碍的测试环境下：金钱类需求进入操作流程（提示开无障碍），而不是一开始就被拒绝
        val money = ScreenAgent.run(AppConfig("http://127.0.0.1:1", "t", ""), "帮我转账一百元")
        assertEquals("NEED_ACCESSIBILITY", money.outcome)

        // 密码/卸载类仍在接触屏幕前拒绝
        val pwd = ScreenAgent.run(AppConfig("http://127.0.0.1:1", "t", ""), "帮我输入支付密码")
        assertEquals("FAILED", pwd.outcome)
        assertTrue(pwd.message.contains("敏感") || pwd.message.contains("不能代办"))
        val uninstall = ScreenAgent.run(AppConfig("http://127.0.0.1:1", "t", ""), "把那个应用卸载")
        assertEquals("FAILED", uninstall.outcome)
    }

    @Test
    fun onlyRealPaymentOrCheckoutPagesTriggerHandOver() {
        // 真正的付款/收银台/订单/转账/绑卡页面：停止并由用户本人接手
        for (s in listOf(
            "收银台 确认订单 ¥25.00 提交订单",
            "请输入支付密码",
            "确认付款",
            "转账金额 收款人 银行卡号",
            "确认支付 立即支付",
            "付款码 向商家付款",
            "确认还款 立即还款 分期付款",
            "确认购买", "添加银行卡 绑定银行卡"
        )) {
            assertTrue("应为付款/收银页面: $s", ScreenPolicy.isPaymentScreen(s))
            assertTrue("应触发停止并由用户接手: $s", ScreenPolicy.isSensitiveScreen(s))
        }
        // 支付/钱包/银行应用首页常见文字不应在刚开始就误判为付款页面
        for (s in listOf(
            "无线网络 蓝牙 飞行模式",
            "支付宝 扫一扫 收付款 卡包 余额 账单 首页",
            "小米钱包 借款 支付 服务 余额",
            "微信 微信支付 零钱 钱包",
            "手机银行 我的账户 信用卡 理财 贷款",
            "淘宝 购物车 收藏 店铺 客服"
        )) {
            assertFalse("应用首页不应提前判为付款页面: $s", ScreenPolicy.isPaymentScreen(s))
        }
    }

    @Test
    fun tapValidationRejectsSensitiveTargetsPasswordsAndStaleIds() {
        val s = snap(
            el(1, text = "无线网络", clickable = true),
            el(2, text = "立即支付", clickable = true),
            el(3, text = "", desc = "密码输入框", editable = true, password = true)
        )
        assertNull(ScreenPolicy.validate(ScreenAction("TAP", id = 1), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("TAP", id = 2), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("TAP", id = 3), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("TAP", id = 99), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("TAP", id = null), s))
    }

    @Test
    fun setTextValidationRejectsPasswordAndSensitiveInput() {
        val s = snap(
            el(1, editable = true),
            el(2, editable = true, password = true),
            el(3, text = "确定", clickable = true)
        )
        assertNull(ScreenPolicy.validate(ScreenAction("SET_TEXT", id = 1, text = "客厅灯"), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("SET_TEXT", id = 2, text = "123456"), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("SET_TEXT", id = 3, text = "abc"), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("SET_TEXT", id = 1, text = "验证码 1234"), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("SET_TEXT", id = 1, text = " "), s))
    }

    @Test
    fun openSettingsOnlyAllowsWhitelistedSettings() {
        val s = snap(el(1, text = "设置"))
        assertNull(ScreenPolicy.validate(ScreenAction("OPEN_SETTINGS", setting = "WIFI"), s))
        assertNull(ScreenPolicy.validate(ScreenAction("OPEN_SETTINGS", setting = "BLUETOOTH"), s))
        assertNotNull(ScreenPolicy.validate(ScreenAction("OPEN_SETTINGS", setting = "ROOT"), s))
        assertNotNull("不提供系统设置首页入口", ScreenPolicy.validate(ScreenAction("OPEN_SETTINGS", setting = "SETTINGS"), s))
        for (a in listOf("BACK", "HOME", "SWIPE_UP", "SWIPE_DOWN", "WAIT")) {
            assertNull(ScreenPolicy.validate(ScreenAction(a), s))
        }
        assertNotNull(ScreenPolicy.validate(ScreenAction("SHELL"), s))
    }

    @Test
    fun sensitiveScreenTextStopsAgent() {
        assertTrue(ScreenPolicy.isSensitiveScreen("请输入支付密码"))
        assertTrue(ScreenPolicy.isSensitiveScreen("确认支付 ¥12"))
        assertFalse(ScreenPolicy.isSensitiveScreen("无线网络 蓝牙 飞行模式"))
    }

    @Test
    fun agentWithoutAccessibilityAsksToEnableItInsteadOfOperating() {
        ScreenControl.end()
        val res = ScreenAgent.run(
            AppConfig("https://example.invalid/v1/chat/completions", "t", ""),
            "帮我打开无线网络"
        )
        assertEquals("NEED_ACCESSIBILITY", res.outcome)
        assertTrue(res.message.contains("无障碍"))
        assertFalse(ScreenControl.active)
    }

    @Test
    fun controlStateIsSingleFlightAndStopResets() {
        ScreenControl.end()
        assertTrue(ScreenControl.tryBegin())
        assertFalse("同一时刻只允许一个小安操作", ScreenControl.tryBegin())
        ScreenControl.requestStop()
        assertTrue(ScreenControl.stopRequested)
        ScreenControl.end()
        assertFalse(ScreenControl.stopRequested)
        assertTrue(ScreenControl.tryBegin())
        ScreenControl.end()
    }
}
