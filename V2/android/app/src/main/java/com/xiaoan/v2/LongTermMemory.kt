package com.xiaoan.v2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 问小安的本机长期记忆与连续对话（只存在这台手机的私有目录，不上传保存）：
 * - 记录最近多轮问答，翻页/重启后仍可继续对话，并在提问时把最近几轮一起带给模型理解指代；
 * - 从老人原话（以及模型返回的 remember）里学习长期事实：姓名、家人称呼与名字、住址、喜好、过敏、长期用药等；
 * - 当问题靠常识/搜索无法回答、或在问“她/他/那个药/上次说的…”时，先在长期记忆与相关历史片段里查找，
 *   由模型先分析具体指的是谁/哪件事，再回答；记忆里没有就如实说不记得。
 */
object LongTermMemory {
    private const val FILE = "xiaoan_long_memory.json"
    private const val MAX_HISTORY = 120
    private const val MAX_FACTS = 60
    private const val RECENT_TURNS = 6
    private const val RELATED_TURNS = 4

    private val SENSITIVE_SKIP = listOf("密码", "验证码", "银行卡", "卡号", "身份证")
    private val STOP_NGRAMS = setOf(
        "什么", "怎么", "哪个", "我的", "你的", "今天", "现在", "一下", "可以", "这个", "那个", "是不", "不是",
        "有没", "没有", "知道", "告诉", "我们", "他们", "是什", "么样", "怎样", "多少", "一个", "就是", "还是",
        "然后", "因为", "所以", "但是", "如果", "的话", "能不", "不能", "请问", "帮我", "给我", "我想", "我要"
    )

    private fun file(ctx: Context): File = File(ctx.applicationContext.filesDir, FILE)

    @Synchronized
    private fun load(ctx: Context): JSONObject {
        val f = file(ctx)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    @Synchronized
    private fun save(ctx: Context, root: JSONObject) {
        try {
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun trimArray(arr: JSONArray, max: Int): JSONArray {
        val out = JSONArray()
        val start = maxOf(0, arr.length() - max)
        for (i in start until arr.length()) out.put(arr.opt(i))
        return out
    }

    /** 记录一轮问答，供连续对话和后续到记忆中查找。 */
    @Synchronized
    fun addTurn(ctx: Context, question: String, answer: String) {
        val q = question.trim().take(400)
        val a = answer.trim().take(800)
        if (q.isEmpty() || a.isEmpty()) return
        val root = load(ctx)
        val arr = root.optJSONArray("turns") ?: JSONArray()
        arr.put(JSONObject().put("q", q).put("a", a).put("ts", System.currentTimeMillis()))
        root.put("turns", trimArray(arr, MAX_HISTORY))
        save(ctx, root)
    }

    /** 保存一条长期记忆事实（相同 key 更新为最新值）。 */
    @Synchronized
    fun addFact(ctx: Context, key: String, value: String) {
        val v = value.trim().take(120)
        if (v.isEmpty()) return
        if (SENSITIVE_SKIP.any { v.contains(it) }) return
        val k = key.ifBlank { "备注" }
        val root = load(ctx)
        val arr = root.optJSONArray("facts") ?: JSONArray()
        val out = JSONArray()
        var replaced = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("key") == k) {
                if (!replaced) {
                    out.put(JSONObject().put("key", k).put("value", v).put("ts", System.currentTimeMillis()))
                    replaced = true
                }
            } else {
                out.put(o)
            }
        }
        if (!replaced) out.put(JSONObject().put("key", k).put("value", v).put("ts", System.currentTimeMillis()))
        root.put("facts", trimArray(out, MAX_FACTS))
        save(ctx, root)
    }

    /**
     * 纯规则抽取常见个人事实（key → value）：
     * “我叫… / 我女儿叫… / 我住在… / 我喜欢… / 我对…过敏 / 我有高血压 / 我每天吃…片/胶囊”。
     */
    fun extractFacts(question: String): List<Pair<String, String>> {
        val q = question.trim()
        val out = ArrayList<Pair<String, String>>()
        if (q.isEmpty()) return out
        val tail = "([^\\s，。！？!?,;；、]{1,20})"

        Regex("(?:我叫|我的名字(?:是|叫)|我名字(?:是|叫))$tail").find(q)?.let {
            out.add("姓名" to it.groupValues[1].trimEnd('。', '！', '？', '，', '、'))
        }
        val relations = listOf("女儿", "儿子", "闺女", "老伴", "爱人", "孙子", "孙女", "外孙", "外孙女", "女婿", "儿媳", "哥哥", "姐姐", "弟弟", "妹妹")
        for (rel in relations) {
            Regex("我$rel(?:叫|名叫|名字(?:是|叫))$tail").find(q)?.let {
                out.add("${rel}的名字" to it.groupValues[1].trimEnd('。', '！', '？', '，', '、'))
            }
        }
        Regex("我(?:住在|家住|家在|老家在|现住在|现在住在)$tail").find(q)?.let {
            out.add("住址" to it.groupValues[1].trimEnd('。', '！', '？', '，', '、'))
        }
        Regex("我(?:喜欢|爱吃|爱喝|最爱吃|最爱喝|平时爱)$tail").find(q)?.let {
            out.add("喜好" to it.groupValues[1].trimEnd('。', '！', '？', '，', '、'))
        }
        Regex("我对$tail" + "过敏").find(q)?.let {
            out.add("过敏" to it.groupValues[1].trimEnd('。', '！', '？', '，', '、'))
        }
        Regex("我有(高血压|糖尿病|冠心病|心脏病|哮喘|中风|关节炎|胃病|失眠)").find(q)?.let {
            out.add("健康状况" to it.groupValues[1])
        }
        Regex("我(?:每天|平时|长期)?(?:要|在)?吃$tail(?:药|片|胶囊)").find(q)?.let {
            out.add("长期用药" to it.groupValues[1].trimEnd('。', '！', '？', '，', '、'))
        }
        return out.filter { it.second.isNotBlank() && it.second.length <= 24 }
    }

    /** 学习这一轮里的长期事实：本地规则 + 模型返回的 remember（敏感信息不入库）。 */
    fun rememberFromTurn(ctx: Context, question: String, modelRemember: String) {
        for ((k, v) in extractFacts(question)) addFact(ctx, k, v)
        val r = modelRemember.trim().take(120)
        if (r.isNotEmpty() && SENSITIVE_SKIP.none { r.contains(it) }) {
            addFact(ctx, "备注:" + r.take(24), r)
        }
    }

    private fun factText(o: JSONObject): String {
        val k = o.optString("key")
        val v = o.optString("value")
        return if (k == "备注" || k.startsWith("备注:")) v else "$k：$v"
    }

    /** 从问题里提取用于检索旧对话的关键词（二字片段 + 指代/家人称呼）。 */
    fun keywordsOf(question: String): List<String> {
        val clean = question.replace(Regex("[\\s\\p{Punct}，。！？、；：\"“”‘’（）()]"), "")
        val out = LinkedHashSet<String>()
        for (w in listOf("女儿", "儿子", "闺女", "老伴", "爱人", "孙子", "孙女", "外孙", "女婿", "儿媳", "她", "他", "它", "那个", "上次")) {
            if (clean.contains(w)) out.add(w)
        }
        var i = 0
        while (i + 1 < clean.length && out.size < 16) {
            val g = clean.substring(i, i + 2)
            if (g !in STOP_NGRAMS && g[0].toString().matches(Regex("[\\u4e00-\\u9fa5A-Za-z0-9]")) &&
                g[1].toString().matches(Regex("[\\u4e00-\\u9fa5A-Za-z0-9]"))
            ) out.add(g)
            i++
        }
        return out.toList()
    }

    /** 生成 /api/v1/ask 需要的上下文：最近对话 history、长期记忆 memory、相关旧对话 related。 */
    fun contextFor(ctx: Context, question: String): JSONObject? {
        val root = load(ctx)
        val out = JSONObject()
        val turns = root.optJSONArray("turns") ?: JSONArray()
        val start = maxOf(0, turns.length() - RECENT_TURNS)
        val recent = JSONArray()
        for (i in start until turns.length()) {
            val o = turns.optJSONObject(i) ?: continue
            recent.put(JSONObject().put("question", o.optString("q")).put("answer", o.optString("a").take(500)))
        }
        if (recent.length() > 0) out.put("history", recent)

        val facts = root.optJSONArray("facts") ?: JSONArray()
        val memory = JSONArray()
        for (i in maxOf(0, facts.length() - 40) until facts.length()) {
            val o = facts.optJSONObject(i) ?: continue
            val text = factText(o)
            if (text.isNotBlank()) memory.put(text)
        }
        if (memory.length() > 0) out.put("memory", memory)

        // 在更早的对话里找相关片段（问“她/那个药/上次说的”时先到记忆里找）
        val keywords = keywordsOf(question)
        val related = JSONArray()
        if (keywords.isNotEmpty()) {
            var i = start - 1
            while (i >= 0 && related.length() < RELATED_TURNS) {
                val o = turns.optJSONObject(i)
                if (o != null) {
                    val q = o.optString("q")
                    val a = o.optString("a")
                    val text = q + " " + a
                    if (keywords.any { text.contains(it) }) {
                        related.put(JSONObject().put("question", q).put("answer", a.take(400)))
                    }
                }
                i--
            }
        }
        if (related.length() > 0) out.put("related", related)
        return if (out.length() > 0) out else null
    }
}
