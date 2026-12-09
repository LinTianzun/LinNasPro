package com.linnaspro.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.Log

/** 读取当前主题的属性色(供代码里上色用,跟随主题切换)。 */
object ThemeColors {
    /**
     * 兜底色:属性缺失时的应急值。
     *
     * 这里**不再写死一个灰值**——十套主题的明暗差异很大,写死的中性灰在浅色主题下会
     * 变成"深灰字压在浅底上"的可读性事故。改为向平台要 `?android:attr/textColorSecondary`,
     * 它同样来自当前主题,至少与主题明暗一致;连平台属性都取不到才退回 `Color.GRAY`。
     */
    private fun fallback(ctx: Context): Int {
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorSecondary))
        return try {
            ta.getColor(0, Color.GRAY)
        } finally {
            ta.recycle()
        }
    }

    fun color(ctx: Context, attr: Int): Int {
        val ta = ctx.obtainStyledAttributes(intArrayOf(attr))
        return try {
            if (ta.hasValue(0)) {
                ta.getColor(0, fallback(ctx))
            } else {
                // 不再静默兜底:漏配属性会「能跑但颜色全错」,debug 下留一行日志便于定位。
                val fb = fallback(ctx)
                if (BuildConfig.DEBUG) {
                    Log.w("ThemeColors", "missing theme attribute 0x" + Integer.toHexString(attr) + ", falling back to 0x" + Integer.toHexString(fb))
                }
                fb
            }
        } finally {
            ta.recycle()
        }
    }

    fun csl(ctx: Context, attr: Int): ColorStateList = ColorStateList.valueOf(color(ctx, attr))

    fun primary(ctx: Context) = color(ctx, R.attr.lPrimary)
    fun text(ctx: Context) = color(ctx, R.attr.lText)
    fun textDim(ctx: Context) = color(ctx, R.attr.lTextDim)
    fun outline(ctx: Context) = color(ctx, R.attr.lOutline)
}
