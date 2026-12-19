package com.xiaoan.v2

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A-r4 设计系统：对齐 V2/prototype/styles.css 的配色、圆角、字号与线性图标。
 * 老人端正文与触控目标按 UI-brief 放大（≥48dp 可点区域），不引入第三方 UI 依赖。
 */
object Ui {
    // 原型设计令牌
    val INK: Int = 0xFF1C2A27.toInt()
    val MUTED: Int = 0xFF5C6A64.toInt()
    val MUTED_2: Int = 0xFF7A8781.toInt()
    val TEAL: Int = 0xFF0E6B5C.toInt()
    val TEAL_DEEP: Int = 0xFF0A4F44.toInt()
    val TEAL_SOFT: Int = 0xFFE2F0EB.toInt()
    val AMBER: Int = 0xFF9A5B0A.toInt()
    val AMBER_SOFT: Int = 0xFFFBF0DC.toInt()
    val RED: Int = 0xFFB42318.toInt()
    val RED_DEEP: Int = 0xFF8F1C13.toInt()
    val RED_SOFT: Int = 0xFFFBE9E6.toInt()
    val PAPER: Int = 0xFFF4EFE5.toInt()
    val SURFACE: Int = 0xFFFFFDF8.toInt()
    val SURFACE_2: Int = 0xFFF8F4EC.toInt()
    val LINE: Int = 0x1C1C2A27
    val WHITE: Int = 0xFFFFFFFF.toInt()
    val GREEN_DOT: Int = 0xFF1F9D6B.toInt()

    // 兼容旧命名
    val BG: Int = PAPER
    val CARD: Int = SURFACE

    private const val SANS = "sans-serif"

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun dpFloat(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun lightBars(activity: Activity, statusColor: Int, navColor: Int) {
        activity.window.statusBarColor = statusColor
        activity.window.navigationBarColor = navColor
        @Suppress("DEPRECATION")
        var flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        @Suppress("DEPRECATION")
        activity.window.decorView.systemUiVisibility = flags
    }

    fun rounded(
        color: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeDp: Float = 1f,
        context: Context
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = dpFloat(context, radiusDp)
        if (strokeColor != null) setStroke(dpFloat(context, strokeDp).toInt().coerceAtLeast(1), strokeColor)
    }

    fun gradient(
        colors: IntArray,
        radiusDp: Float,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.LEFT_RIGHT,
        strokeColor: Int? = null,
        strokeDp: Float = 1f,
        context: Context
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        this.colors = colors
        this.orientation = orientation
        cornerRadius = dpFloat(context, radiusDp)
        if (strokeColor != null) setStroke(dpFloat(context, strokeDp).toInt().coerceAtLeast(1), strokeColor)
    }

    fun oval(color: Int, strokeColor: Int? = null, strokeDp: Float = 1f, context: Context): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (strokeColor != null) setStroke(dpFloat(context, strokeDp).toInt().coerceAtLeast(1), strokeColor)
        }

    fun ripple(content: Drawable, color: Int = 0x33FFFFFF): Drawable =
        RippleDrawable(ColorStateList.valueOf(color), content, null)

    fun text(
        context: Context,
        value: String,
        sp: Float,
        color: Int = INK,
        bold: Boolean = false,
        lineSpacing: Float = 1.25f,
        gravity: Int = Gravity.START
    ): TextView = TextView(context).apply {
        text = value
        textSize = sp
        setTextColor(color)
        typeface = Typeface.create(SANS, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setLineSpacing(0f, lineSpacing)
        includeFontPadding = false
        this.gravity = gravity
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    fun twoToneTitle(
        context: Context,
        first: String,
        second: String,
        sp: Float,
        firstColor: Int = INK,
        secondColor: Int = TEAL
    ): TextView {
        val tv = text(context, "", sp, firstColor, bold = true, lineSpacing = 1.02f)
        val span = SpannableStringBuilder()
        span.append(first).append("\n")
        val start = span.length
        span.append(second)
        span.setSpan(ForegroundColorSpan(secondColor), start, span.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        tv.text = span
        return tv
    }

    fun icon(context: Context, icon: Int, sizeDp: Int, color: Int, strokeDp: Float = 1.8f): UiIcon =
        UiIcon(context, icon, sizeDp, color, strokeDp)

    fun pillLabel(
        context: Context,
        value: String,
        sp: Float,
        color: Int,
        bgColor: Int,
        bold: Boolean = true,
        padH: Int = 9,
        padV: Int = 4
    ): TextView = text(context, value, sp, color, bold = bold).apply {
        background = rounded(bgColor, 999f, context = context)
        setPadding(dp(context, padH), dp(context, padV), dp(context, padH), dp(context, padV))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        isSingleLine = true
    }

    fun spacer(context: Context, heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(context, heightDp))
    }

    fun spacerW(context: Context, widthDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, widthDp), 1)
    }

    fun margin(view: View, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, context: Context): View {
        val lp = view.layoutParams
        if (lp is LinearLayout.LayoutParams) {
            lp.setMargins(dp(context, l), dp(context, t), dp(context, r), dp(context, b))
            view.layoutParams = lp
        } else if (lp is ViewGroup.MarginLayoutParams) {
            lp.setMargins(dp(context, l), dp(context, t), dp(context, r), dp(context, b))
            view.layoutParams = lp
        } else {
            view.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(context, l), dp(context, t), dp(context, r), dp(context, b)) }
        }
        return view
    }

    fun matchWidth(view: View): View {
        val lp = view.layoutParams
        if (lp != null) {
            lp.width = LinearLayout.LayoutParams.MATCH_PARENT
            view.layoutParams = lp
        }
        return view
    }

    fun card(context: Context, paddingDp: Int = 16, radiusDp: Float = 18f): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, paddingDp), dp(context, paddingDp), dp(context, paddingDp), dp(context, paddingDp))
            background = rounded(SURFACE, radiusDp, LINE, 1f, context)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }

    fun edit(
        context: Context,
        hint: String,
        value: String,
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): EditText = EditText(context).apply {
        this.hint = hint
        setText(value)
        this.inputType = inputType
        textSize = 16f
        setTextColor(INK)
        setHintTextColor(0xFFA3ADA8.toInt())
        typeface = Typeface.create(SANS, Typeface.NORMAL)
        includeFontPadding = false
        setSingleLine(true)
        setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12))
        background = rounded(WHITE, 10f, LINE, 1f, context)
        minHeight = dp(context, 48)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) }
    }

    fun primaryButton(
        context: Context,
        label: String,
        bg: Int = TEAL,
        fg: Int = WHITE,
        minHeightDp: Int = 50,
        radiusDp: Float = 14f,
        shadow: Boolean = true
    ): TextView = text(context, label, 16f, fg, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(context, minHeightDp)
        setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
        background = ripple(rounded(bg, radiusDp, context = context), if (fg == WHITE) 0x33FFFFFF else 0x220E6B5C)
        isClickable = true
        isFocusable = true
        if (shadow) elevation = dpFloat(context, 2f)
    }

    fun setupRevealTransition(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            view.transitionName = view.transitionName
        }
    }
}

/** 颜色常量：兼容直接引用 Color 值。 */
fun mixColor(base: Int, overlay: Int, alpha: Float): Int {
    val a = alpha.coerceIn(0f, 1f)
    val r = (Color.red(base) * (1 - a) + Color.red(overlay) * a).toInt()
    val g = (Color.green(base) * (1 - a) + Color.green(overlay) * a).toInt()
    val b = (Color.blue(base) * (1 - a) + Color.blue(overlay) * a).toInt()
    return Color.rgb(r, g, b)
}

object Icons {
    const val WAVE = 1
    const val LOCK = 2
    const val MIC = 3
    const val PERSON = 4
    const val BELL = 5
    const val SWAP = 6
    const val CLOCK = 7
    const val SLIDERS = 8
    const val CHECK = 9
    const val ALERT = 10
    const val WRENCH = 11
    const val BELL_DOT = 12
    const val PHONE = 13
    const val BAG = 14
    const val FAMILY = 15
    const val LIST = 16
}

/** 原型线性图标：Canvas 绘制，无外部资源依赖。 */
class UiIcon(
    context: Context,
    private val icon: Int,
    sizeDp: Int,
    private val color: Int,
    private val strokeDp: Float = 1.8f
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@UiIcon.color
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        layoutParams = ViewGroup.LayoutParams(Ui.dp(context, sizeDp), Ui.dp(context, sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setTint(newColor: Int) {
        paint.color = newColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val box = if (icon == Icons.WAVE) 30f else if (icon == Icons.LOCK || icon == Icons.CHECK || icon == Icons.ALERT || icon == Icons.WRENCH) 20f else 24f
        val s = width.toFloat() / box
        paint.strokeWidth = Ui.dpFloat(context, if (icon == Icons.WAVE) 2.2f else strokeDp)
        canvas.save()
        canvas.scale(s, s)
        when (icon) {
            Icons.WAVE -> drawWave(canvas)
            Icons.LOCK -> drawLock(canvas)
            Icons.MIC -> drawMic(canvas)
            Icons.PERSON -> drawPerson(canvas)
            Icons.BELL -> drawBell(canvas, false)
            Icons.BELL_DOT -> drawBell(canvas, true)
            Icons.SWAP -> drawSwap(canvas)
            Icons.CLOCK -> drawClock(canvas)
            Icons.SLIDERS -> drawSliders(canvas)
            Icons.CHECK -> drawCheck(canvas)
            Icons.ALERT -> drawAlert(canvas)
            Icons.WRENCH -> drawWrench(canvas)
            Icons.PHONE -> drawPhone(canvas)
            Icons.BAG -> drawBag(canvas)
            Icons.FAMILY -> drawFamily(canvas)
            Icons.LIST -> drawList(canvas)
        }
        canvas.restore()
    }

    private fun drawWave(c: Canvas) {
        val p = Path().apply {
            moveTo(8.5f, 15f)
            cubicTo(10.4f, 15f, 10.4f, 11f, 12.3f, 11f)
            cubicTo(14.2f, 11f, 14.2f, 19f, 16.1f, 19f)
            cubicTo(18.0f, 19f, 18.0f, 13f, 19.9f, 13f)
            cubicTo(21.0f, 13f, 21.9f, 14f, 23.0f, 15f)
        }
        c.drawPath(p, paint)
    }

    private fun drawLock(c: Canvas) {
        val rect = RectF(4.2f, 8.6f, 15.8f, 16.8f)
        c.drawRoundRect(rect, 2.2f, 2.2f, paint)
        val p = Path().apply {
            moveTo(6.8f, 8.4f)
            lineTo(6.8f, 6.5f)
            cubicTo(6.8f, 4.7f, 8.2f, 3.3f, 10f, 3.3f)
            cubicTo(11.8f, 3.3f, 13.2f, 4.7f, 13.2f, 6.5f)
            lineTo(13.2f, 8.4f)
            moveTo(10f, 12f)
            lineTo(10f, 13.8f)
        }
        c.drawPath(p, paint)
    }

    private fun drawMic(c: Canvas) {
        val capsule = RectF(8.5f, 3f, 15.5f, 14f)
        c.drawRoundRect(capsule, 3.5f, 3.5f, paint)
        val arc = RectF(5.5f, 5.2f, 18.5f, 18f)
        c.drawArc(arc, 0f, 180f, false, paint)
        val p = Path().apply {
            moveTo(12f, 18f); lineTo(12f, 21f)
            moveTo(8.5f, 21f); lineTo(15.5f, 21f)
        }
        c.drawPath(p, paint)
    }

    private fun drawPerson(c: Canvas) {
        c.drawCircle(12f, 8f, 3.6f, paint)
        val p = Path().apply {
            moveTo(4.8f, 20f)
            cubicTo(5.5f, 16.6f, 8.2f, 14.5f, 12f, 14.5f)
            cubicTo(15.8f, 14.5f, 18.5f, 16.6f, 19.2f, 20f)
        }
        c.drawPath(p, paint)
    }

    private fun drawBell(c: Canvas, withDot: Boolean) {
        val p = Path().apply {
            moveTo(18f, 8f)
            cubicTo(18f, 4.686f, 15.314f, 2f, 12f, 2f)
            cubicTo(8.686f, 2f, 6f, 4.686f, 6f, 8f)
            cubicTo(6f, 15f, 3.5f, 15f, 3.5f, 16.5f)
            lineTo(20.5f, 16.5f)
            cubicTo(20.5f, 15f, 18f, 15f, 18f, 8f)
            close()
        }
        c.drawPath(p, paint)
        val clap = Path().apply {
            moveTo(9.5f, 19.5f)
            cubicTo(10.0f, 21.1f, 11.0f, 22f, 12f, 22f)
            cubicTo(13.0f, 22f, 14.0f, 21.1f, 14.5f, 19.5f)
        }
        c.drawPath(clap, paint)
        if (withDot) {
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@UiIcon.color; style = Paint.Style.FILL }
            c.drawCircle(17.2f, 16.8f, 2.6f, fill)
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFDF8.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.6f
            }
            c.drawCircle(17.2f, 16.8f, 3.1f, ring)
        }
    }

    private fun drawSwap(c: Canvas) {
        val p = Path().apply {
            moveTo(5f, 8f); lineTo(19f, 8f)
            moveTo(15f, 4f); lineTo(19f, 8f); lineTo(15f, 12f)
            moveTo(19f, 16f); lineTo(5f, 16f)
            moveTo(9f, 12f); lineTo(5f, 16f); lineTo(9f, 20f)
        }
        c.drawPath(p, paint)
    }

    private fun drawClock(c: Canvas) {
        c.drawCircle(12f, 12f, 8.5f, paint)
        val p = Path().apply {
            moveTo(12f, 7.5f); lineTo(12f, 12f); lineTo(15f, 14f)
        }
        c.drawPath(p, paint)
    }

    private fun drawSliders(c: Canvas) {
        val p = Path().apply {
            moveTo(5f, 7f); lineTo(13f, 7f)
            moveTo(17f, 7f); lineTo(19f, 7f)
            moveTo(5f, 17f); lineTo(7f, 17f)
            moveTo(11f, 17f); lineTo(19f, 17f)
            moveTo(5f, 12f); lineTo(17f, 12f)
        }
        c.drawPath(p, paint)
        c.drawCircle(15f, 7f, 2f, paint)
        c.drawCircle(9f, 17f, 2f, paint)
    }

    private fun drawCheck(c: Canvas) {
        val p = Path().apply {
            moveTo(4f, 10.5f); lineTo(8f, 14.5f); lineTo(16f, 5.5f)
        }
        c.drawPath(p, paint)
    }

    private fun drawAlert(c: Canvas) {
        val p = Path().apply {
            moveTo(10f, 2.8f); lineTo(17.4f, 16f); lineTo(2.6f, 16f); close()
            moveTo(10f, 7.4f); lineTo(10f, 11.2f)
            moveTo(10f, 13.8f); lineTo(10f, 13.9f)
        }
        c.drawPath(p, paint)
    }

    private fun drawPhone(c: Canvas) {
        val p = Path().apply {
            moveTo(4f, 3f); lineTo(8f, 3f); lineTo(10f, 8f); lineTo(7f, 10f)
            cubicTo(8.5f, 13.2f, 10.8f, 15.5f, 14f, 17f)
            lineTo(16f, 14f); lineTo(21f, 16f); lineTo(21f, 20f)
            cubicTo(20.5f, 21.5f, 18f, 21.5f, 15.5f, 21f)
            cubicTo(9f, 19f, 5f, 15f, 3f, 8.5f)
            cubicTo(2.5f, 6f, 2.5f, 3.5f, 4f, 3f); close()
        }
        c.drawPath(p, paint)
    }

    private fun drawBag(c: Canvas) {
        val p = Path().apply {
            moveTo(4f, 7f); lineTo(20f, 7f); lineTo(21f, 21f); lineTo(3f, 21f); close()
            moveTo(8f, 10f); lineTo(8f, 6f)
            cubicTo(8f, 3.8f, 9.8f, 2f, 12f, 2f)
            cubicTo(14.2f, 2f, 16f, 3.8f, 16f, 6f)
            lineTo(16f, 10f)
        }
        c.drawPath(p, paint)
    }

    private fun drawFamily(c: Canvas) {
        c.drawCircle(9f, 8f, 3.4f, paint)
        val p = Path().apply {
            moveTo(2.5f, 21f); lineTo(2.5f, 19.5f)
            cubicTo(2.5f, 16.3f, 5.4f, 14.2f, 9f, 14.2f)
            cubicTo(12.6f, 14.2f, 15.5f, 16.3f, 15.5f, 19.5f); lineTo(15.5f, 21f)
            moveTo(17f, 5f)
            cubicTo(20.5f, 7f, 20.5f, 11f, 17f, 13f)
            moveTo(18f, 15.5f)
            cubicTo(21f, 16.5f, 22f, 18.5f, 22f, 21f)
        }
        c.drawPath(p, paint)
    }

    private fun drawList(c: Canvas) {
        val rect = RectF(5f, 3f, 19f, 21f)
        c.drawRoundRect(rect, 3.5f, 3.5f, paint)
        val p = Path().apply {
            moveTo(8.5f, 8f); lineTo(15.5f, 8f)
            moveTo(8.5f, 12f); lineTo(15.5f, 12f)
            moveTo(8.5f, 16f); lineTo(13f, 16f)
        }
        c.drawPath(p, paint)
    }

    private fun drawWrench(c: Canvas) {
        val p = Path().apply {
            moveTo(12.8f, 3.2f)
            cubicTo(10.2f, 2.6f, 7.8f, 4.6f, 7.8f, 8.4f)
            lineTo(3f, 13.4f)
            lineTo(5.6f, 16f)
            lineTo(10.4f, 11.2f)
            cubicTo(13.2f, 11.6f, 15.6f, 9.6f, 15.8f, 6f)
            lineTo(13.2f, 8.8f)
            lineTo(11f, 8.4f)
            lineTo(10.6f, 6.2f)
            close()
        }
        c.drawPath(p, paint)
    }
}
