package com.linnaspro.app

import android.content.Context
import android.content.res.ColorStateList
import android.util.Log

/** 读取当前主题的属性色(供代码里上色用,跟随主题切换)。 */
object ThemeColors {
    /** 兜底色:属性缺失时的应急值。正常主题里每个 `l*` 属性都有值,走到这里说明清单/主题漏配。 */
    private const val FALLBACK = 0xFF88919F.toInt()

    fun color(ctx: Context, attr: Int): Int {
        val ta = ctx.obtainStyledAttributes(intArrayOf(attr))
        return try {
            if (ta.hasValue(0)) {
                ta.getColor(0, FALLBACK)
            } else {
                // 不再静默兜底:漏配属性会「能跑但颜色全错」,debug 下留一行日志便于定位。
                if (BuildConfig.DEBUG) {
                    Log.w("ThemeColors", "missing theme attribute 0x" + Integer.toHexString(attr) + ", falling back to 0x" + Integer.toHexString(FALLBACK))
                }
                FALLBACK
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
