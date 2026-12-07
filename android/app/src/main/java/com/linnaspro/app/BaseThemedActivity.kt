package com.linnaspro.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * 样式 05:所有 Activity 的统一主题入口。
 *
 * `setTheme` 必须在 `super.onCreate` 之前调用,否则窗口背景与主题属性仍取清单里声明的
 * `Theme.LinNasPro.Child`(按点号继承自墨蓝深色),用户选了云白/暖沙/丁香/桃粉就会在这一页
 * 突然变回深色。新页面继承本类即可,不必各自再写一遍,也不可能漏。
 */
open class BaseThemedActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
    }
}
