package com.xiaoan.v2

/** 只从本次事件选择有限事实。匹配到的原文、自由回复和历史记忆都不拼入摘要。 */
object EventSummary {
    private val places = listOf("卫生间", "浴室", "厨房", "客厅", "卧室", "走廊", "楼梯间", "阳台", "玄关", "门口", "楼下", "洗手间", "厕所", "餐厅")
    private val times = listOf("刚才", "刚刚", "今天早上", "今天下午", "今晚", "昨晚", "昨天", "这几天")
    private val skip = Regex("如果|假如|要是|万一|假设|新闻|电影|别人家|邻居|听说|以前|去年|别告诉|不要告诉|保密")
    private val negative = Regex("(?:没有|不是|没|并非|否认|不曾|不会|还没)(?:发生|出现|感觉|再|人|闻到|看到|发现|真的|在|过|了|我){0,3}$")
    private val split = Regex("[，。！？、；,;!?\\n]|但是|不过|而是|只是")
    private data class Signal(val fact: String, val pattern: Regex, val check: String)
    private fun signal(fact: String, pattern: String, check: String) = Signal(fact, Regex(pattern), check)
    private val signals = listOf(
        signal("出现明火", "着火|起火|失火|明火|烧起来", "是否已到安全位置"),
        signal("有烟雾", "冒烟|浓烟|有烟", "是否已到安全位置"),
        signal("闻到燃气味", "(煤气|燃气|天然气)(的)?味", "是否已远离现场"),
        signal("疑似漏气", "漏气|燃气泄漏|煤气泄漏", "是否已远离现场"),
        signal("疑似漏电或触电", "漏电|触电|被电到", "是否已远离现场"),
        signal("有人摔倒", "摔倒|跌倒|滑倒|摔了?一跤|摔下|摔在|摔了|摔伤", "能否回应、身边是否有人"),
        signal("无法自行起身", "起不来|爬不起来|站不起来|没法起来|无法起身", "能否回应、身边是否有人"),
        signal("胸部疼痛", "胸口?(疼|痛)|胸前疼", "不适是否仍在持续、身边是否有人"),
        signal("胸闷", "胸闷|胸口发?闷", "不适是否仍在持续、身边是否有人"),
        signal("呼吸困难", "呼吸困难|喘不[上过]气|透不过气|不能呼吸", "能否回应、身边是否有人"),
        signal("无法唤醒或意识异常", "昏迷|叫不醒|晕倒|不省人事|意识不清", "现场是否有人协助"),
        signal("说话不清", "口齿不清|说话不清|说不清楚话", "身边是否有人协助"),
        signal("肢体无力", "手脚无力|半边身子没劲|半身无力", "身边是否有人协助"),
        signal("出血", "流血|出血|吐血|咳血", "受伤情况、身边是否有人"),
        signal("有人受伤", "受伤|烧伤|烫伤|被撞|车祸", "受伤情况、身边是否有人"),
        signal("疑似噎住", "噎住|噎到|卡喉", "现场是否有人协助"),
        signal("出现抽搐", "抽搐|抽风", "现场是否有人协助"),
        signal("可能误服药物或中毒", "中毒|吃错药|误服", "现场是否有人协助"),
        signal("有人被困", "被锁|被困|困在", "所在位置、身边是否有人"),
        signal("有自伤风险", "自杀|轻生|不想活|活不下去|寻死", "所在位置、身边是否有人"),
        signal("有人呼救", "救命|呼救|快来救", "所在位置和求助原因")
    )

    private fun clauses(text: String) = text.replace(Regex("\\s+"), "").split(split)
        .filter { it.isNotEmpty() && !skip.containsMatchIn(it) }

    fun urgent(text: String): String {
        val parts = clauses(text)
        val matches = parts.flatMap { part ->
            signals.mapNotNull { s ->
                val hit = s.pattern.find(part) ?: return@mapNotNull null
                if (negative.containsMatchIn(part.take(hit.range.first))) null else s to part
            }
        }.distinctBy { it.first.fact }.take(3)
        if (matches.isEmpty()) return PrivacyPolicy.SUMMARY_URGENT
        val (first, context) = matches.first()
        val place = places.singleOrNull { it in context }
        val time = times.singleOrNull { it in context }
        val facts = matches.joinToString("，") { it.first.fact }
        val alone = if (parts.any { Regex("只有我一个人|就我一个人|身边没人|一个人在家").containsMatchIn(it) && !it.contains("不是") }) "，提到独处" else ""
        val details = listOfNotNull(time, place).joinToString(" · ")
        return (if (details.isEmpty()) "" else "$details｜") +
            "求助中提到$facts$alone。请立即联系，确认${first.check}。"
    }

    fun repair(text: String): String {
        val parts = clauses(text)
        val context = parts.firstOrNull { "灯" in it } ?: return PrivacyPolicy.SUMMARY_REPAIR
        val place = places.singleOrNull { it in context }.orEmpty()
        val lamp = listOf("吸顶灯", "台灯", "吊灯", "壁灯", "床头灯", "灯泡", "筒灯", "顶灯").firstOrNull { it in context } ?: "灯"
        val time = times.singleOrNull { it in context }.orEmpty()
        val issue = when {
            Regex("忽明忽暗|一闪一闪|闪烁|老闪|总闪|直闪|在闪").containsMatchIn(context) -> "反复闪烁"
            "时亮时不亮" in context -> "时亮时不亮"
            Regex("不亮|没亮|打不开|开不了").containsMatchIn(context) -> "无法点亮"
            "坏" in context -> "可能损坏"
            else -> "需要检修"
        }
        val follow = when {
            parts.any { Regex("看不清路|看不见路|摸黑走").containsMatchIn(it) } -> "还提到看不清路，请先确认照明是否够用，再安排维修。"
            "换灯泡" in context -> "提到需要更换灯泡，请联系确认灯泡规格和上门时间。"
            issue == "反复闪烁" -> "请确认闪烁是否持续，商量何时安排检修。"
            else -> "请确认是否影响日常照明，商量何时安排维修。"
        }
        return "$time$place$lamp$issue。$follow"
    }
}
