package com.xiaoan.v2

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * 机主位置解析（供小安回答天气/本地信息用，不上传完整对话）：
 * 1) 当前问题里明确提到的城市（如“今天青岛天气怎么样”“我在北京”）→ 记住为长期位置；
 * 2) 已授予定位权限时读取系统最近一次 GPS/网络定位并反查城市 → 记住；
 * 3) 否则使用长期记忆里学到的城市；都没有则返回空（由小安如实询问/说明）。
 */
object LocationMemory {
    private const val PREFS = "xiaoan_memory"
    private const val KEY_CITY = "learned_city"

    // 常见城市/地区名，按尽量长的名称优先匹配；与后端检测列表保持同类覆盖。
    private val CITIES = listOf(
        "北京", "上海", "天津", "重庆", "广州", "深圳", "珠海", "佛山", "东莞", "中山", "惠州", "汕头",
        "济南", "青岛", "烟台", "潍坊", "临沂", "济宁", "淄博", "威海", "泰安", "德州", "聊城", "菏泽", "枣庄", "日照", "滨州", "东营",
        "石家庄", "唐山", "保定", "邯郸", "邢台", "沧州", "廊坊", "衡水", "秦皇岛", "张家口", "承德",
        "太原", "大同", "长治", "临汾", "运城", "晋中", "吕梁", "忻州", "晋城", "朔州", "阳泉",
        "呼和浩特", "包头", "赤峰", "鄂尔多斯", "通辽", "呼伦贝尔",
        "沈阳", "大连", "鞍山", "抚顺", "锦州", "营口", "盘锦", "丹东", "葫芦岛", "朝阳", "铁岭", "本溪", "辽阳",
        "长春", "吉林", "四平", "通化", "松原", "延边", "白城", "白山", "辽源",
        "哈尔滨", "齐齐哈尔", "大庆", "牡丹江", "佳木斯", "鸡西", "绥化", "黑河", "伊春", "鹤岗", "双鸭山",
        "南京", "苏州", "无锡", "常州", "南通", "徐州", "扬州", "盐城", "泰州", "镇江", "淮安", "连云港", "宿迁",
        "杭州", "宁波", "温州", "嘉兴", "绍兴", "金华", "台州", "湖州", "衢州", "丽水", "舟山",
        "合肥", "芜湖", "蚌埠", "安庆", "阜阳", "黄山", "马鞍山", "滁州", "宿州", "六安", "淮南", "淮北", "铜陵", "宣城", "池州", "亳州",
        "福州", "厦门", "泉州", "漳州", "莆田", "三明", "南平", "龙岩", "宁德",
        "南昌", "赣州", "九江", "上饶", "宜春", "吉安", "抚州", "景德镇", "萍乡", "新余", "鹰潭",
        "郑州", "洛阳", "开封", "新乡", "南阳", "许昌", "平顶山", "安阳", "焦作", "商丘", "信阳", "周口", "驻马店", "濮阳", "漯河", "三门峡", "鹤壁", "济源",
        "武汉", "宜昌", "襄阳", "荆州", "黄冈", "孝感", "十堰", "荆门", "黄石", "咸宁", "随州", "鄂州", "恩施",
        "长沙", "株洲", "湘潭", "衡阳", "岳阳", "常德", "邵阳", "益阳", "郴州", "永州", "怀化", "娄底", "张家界", "湘西",
        "南宁", "柳州", "桂林", "梧州", "北海", "玉林", "百色", "钦州", "河池", "贵港", "防城港", "贺州", "来宾", "崇左",
        "海口", "三亚", "儋州", "琼海", "万宁", "文昌",
        "成都", "绵阳", "德阳", "南充", "宜宾", "泸州", "达州", "乐山", "自贡", "内江", "遂宁", "眉山", "广安", "攀枝花", "雅安", "广元", "巴中", "资阳",
        "贵阳", "遵义", "六盘水", "安顺", "毕节", "铜仁",
        "昆明", "大理", "丽江", "曲靖", "玉溪", "红河", "文山", "楚雄", "昭通", "保山", "普洱", "西双版纳",
        "拉萨", "日喀则", "昌都", "林芝", "山南", "那曲",
        "西安", "咸阳", "宝鸡", "渭南", "汉中", "榆林", "延安", "安康", "商洛", "铜川",
        "兰州", "天水", "酒泉", "嘉峪关", "张掖", "武威", "白银", "定西", "庆阳", "平凉", "陇南",
        "西宁", "海东", "银川", "石嘴山", "吴忠", "固原", "中卫",
        "乌鲁木齐", "喀什", "克拉玛依", "伊犁", "昌吉", "阿克苏", "库尔勒", "哈密", "吐鲁番", "石河子",
        "香港", "澳门", "台北", "高雄", "台中",
        "山东", "江苏", "浙江", "安徽", "福建", "江西", "河南", "湖北", "湖南", "广东", "广西", "海南", "四川", "贵州", "云南",
        "陕西", "甘肃", "青海", "辽宁", "吉林", "黑龙江", "山西", "河北", "内蒙古", "新疆", "西藏", "宁夏"
    ).sortedByDescending { it.length }

    fun detectCity(text: String): String? {
        val compact = text.replace(Regex("\\s+"), "")
        if (compact.isEmpty()) return null
        return CITIES.firstOrNull { compact.contains(it) }
    }

    fun remember(ctx: Context, city: String) {
        val c = city.trim().removeSuffix("市").removeSuffix("省")
        if (c.isEmpty()) return
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_CITY, c).apply()
    }

    fun learnedCity(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CITY, "").orEmpty().trim()

    private fun hasLocationPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** 已授予定位权限时读取最近一次系统定位并反查城市；不做弹窗、不主动打扰老人。 */
    fun gpsCity(ctx: Context): String? {
        if (!hasLocationPermission(ctx)) return null
        return try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            var best: Location? = null
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
                val loc = try { lm.getLastKnownLocation(provider) } catch (_: Exception) { null } ?: continue
                if (best == null || loc.time > best.time) best = loc
            }
            val loc = best ?: return null
            // 超过 24 小时的旧定位不用于回答“今天天气”
            if (System.currentTimeMillis() - loc.time > 24L * 3600L * 1000L) return null
            if (!Geocoder.isPresent()) return null
            val addresses = Geocoder(ctx, Locale.CHINA).getFromLocation(loc.latitude, loc.longitude, 1) ?: return null
            val addr = addresses.firstOrNull() ?: return null
            listOf(addr.locality, addr.subAdminArea, addr.adminArea)
                .firstOrNull { !it.isNullOrBlank() }
                ?.trim()?.removeSuffix("市")?.removeSuffix("省")?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 长期记忆学习：从本机私有历史问答（conversations/question_*.md）里找最近一次提到的城市并记住。
     * 只读取老人本机文件，不上传；已有记忆时不重复扫描。
     */
    fun learnFromHistory(ctx: Context) {
        if (learnedCity(ctx).isNotEmpty()) return
        val dir = java.io.File(ctx.applicationContext.filesDir, "conversations")
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("question_") && f.name.endsWith(".md") }
            ?.sortedByDescending { it.lastModified() } ?: return
        for (f in files.take(80)) {
            val text = try { f.readText(Charsets.UTF_8) } catch (_: Exception) { continue }
            detectCity(text)?.let {
                remember(ctx, it)
                return
            }
        }
    }

    /** 返回本次提问可用的机主城市：当前问题提到的城市 > GPS/网络定位 > 长期记忆（必要时从历史问答学习）。 */
    fun resolveCity(ctx: Context, question: String): String {
        detectCity(question)?.let {
            remember(ctx, it)
            return it
        }
        gpsCity(ctx)?.let {
            remember(ctx, it)
            return it
        }
        var learned = learnedCity(ctx)
        if (learned.isEmpty()) {
            learnFromHistory(ctx)
            learned = learnedCity(ctx)
        }
        return learned
    }
}
