package com.xiaoan.v2

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*
import kotlin.random.Random

/** 本地生成云纹，动画只改变纹理坐标，不读取麦克风。 */
internal class VoiceOrb(context: Context) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val circle = Path().apply { addCircle(0f,0f,1f,Path.Direction.CW) }
    private val mesh = 32
    private val points = FloatArray((mesh+1)*(mesh+1)*2)
    private val cloud = makeCloud()
    private var phase = 0f
    private val motion = ValueAnimator.ofFloat(0f, 2f*PI.toFloat()).apply {
        duration = 12400
        repeatCount = ValueAnimator.INFINITE
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible || (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
            motion.cancel()
        } else if (!motion.isStarted) motion.start()
    }
    override fun onDetachedFromWindow() {
        motion.cancel()
        super.onDetachedFromWindow()
    }

    // Generate once per view. Four scales of smooth noise break up the edges of the mist.
    private fun makeCloud(): Bitmap {
        val rng = Random(51)
        val field = FloatArray(128*128) { rng.nextFloat() - .5f }
        fun ease(t: Float) = t*t*(3f-2f*t)
        fun noise(x: Float,y: Float): Float {
            val i = x.toInt()
            val j = y.toInt()
            val k = j*128+i
            val a = ease(x-i)
            val b = ease(y-j)
            return (field[k]*(1-a)+field[k+1]*a)*(1-b) +
                (field[k+128]*(1-a)+field[k+129]*a)*b
        }
        val colors = intArrayOf(0xffd3f8eb.toInt(),0xfffafffd.toInt(),0xfff5fffb.toInt(),
            0xffb4f6dd.toInt(),0xff54dfa9.toInt(),0xff11be87.toInt(),0xff009868.toInt(),0xff00674f.toInt())
        val side = 320
        val pixels = IntArray(side*side)
        for (j in 0 until side) for (i in 0 until side) {
            val x = i*2.6f/side-1.3f
            val y = j*2.6f/side-1.3f
            val u = x+2f
            val v = y+2f
            val fog = noise(u*2.6f,v*2.6f)*.56f + noise(u*6,v*6)*.25f +
                noise(u*14,v*14)*.10f + noise(u*32,v*32)*.036f
            val level = y + .17f*sin(3.8f*x+.6f) + .13f*x + .18f*x*x + fog
            val t = (3.3f+level*3.65f).coerceIn(0f,6.999f)
            pixels[j*side+i] = androidx.core.graphics.ColorUtils.blendARGB(
                colors[t.toInt()], colors[t.toInt()+1], t-t.toInt())
        }
        return Bitmap.createBitmap(pixels,side,side,Bitmap.Config.ARGB_8888)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = min(width,height)*.402f
        if (radius <= 0f) return
        canvas.save()
        canvas.translate(width*.5f,height*.5f)
        canvas.scale(radius,radius)
        canvas.clipPath(circle)
        var index = 0
        for (row in 0..mesh) {
            val y = row*2.6f/mesh-1.3f
            val drift = .145f*sin(phase+y*2.4f)
            for (col in 0..mesh) {
                val x = col*2.6f/mesh-1.3f
                points[index++] = x+drift+.051f*cos(phase*2+x*3-y*4)
                points[index++] = y+.145f*sin(phase+x*2.3f)+.075f*cos(phase*2-x*4+y*2)
            }
        }
        canvas.drawBitmapMesh(cloud,mesh,mesh,points,0,null,0,ink)
        canvas.restore()
    }
}
