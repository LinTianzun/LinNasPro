package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 无障碍与图标护栏(样式 07 / 08)。
 *
 * 评审要求:可点区域不得小于 48dp;自定义容器上的 clickable 要有按钮语义;
 * 启动图标五个密度目录 + 自适应前景必须成套存在,且 manifest 指向 mipmap 而不是旧的矢量图。
 *
 * 纯 JVM 测试(Gradle 单测的工作目录是 `android/app`),所以路径尝试三种相对位置。
 */
class A11yTest {

    private fun appDir(): File {
        val candidates = listOf("src/main", "app/src/main", "../app/src/main")
        for (c in candidates) {
            val f = File(c)
            if (f.isDirectory) return f
        }
        error("找不到 src/main 目录（cwd=${File(".").absolutePath}）")
    }

    private fun read(relative: String): String {
        val f = File(appDir(), relative)
        assertTrue("缺少文件 $relative", f.isFile)
        return f.readText()
    }

    private fun dimens(name: String): Int {
        val m = Regex("""<dimen name="$name">(\d+)dp</dimen>""").find(read("res/values/dimens.xml"))
        assertTrue("dimens.xml 里找不到 $name", m != null)
        return m!!.groupValues[1].toInt()
    }

    @Test
    fun 触摸目标令牌不小于48dp() {
        assertTrue("touch_target 必须 >= 48dp", dimens("touch_target") >= 48)
        assertTrue("button_height 必须 >= 48dp", dimens("button_height") >= 48)
    }

    @Test
    fun SubAction按钮不低于48dp() {
        val src = read("java/com/linnaspro/app/ui/common/SubScreen.kt")
        assertTrue("SubAction 应该用 heightIn(min = 48.dp)", src.contains("heightIn(min = 48.dp)"))
        assertTrue("SubAction 不应再固定 42dp 高", !src.contains(".height(42.dp)"))
    }

    @Test
    fun 没有小于48dp的可点图标按钮() {
        // 旧写法:Modifier.size(40.dp).clip(...).clickable(...) —— 命中即回归。
        // 只看紧跟 size(40.dp) 之后 60 个字符内是否出现 .clickable,避免误伤「40dp 纯装饰图标」。
        val hits = mutableListOf<String>()
        File(appDir(), "java/com/linnaspro/app").walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .forEach { f ->
                val text = f.readText()
                Regex("""size\(\s*40\.dp\s*\)""").findAll(text).forEach { m ->
                    val tail = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 61))
                    if (tail.contains(".clickable")) {
                        val line = text.substring(0, m.range.first).count { it == '\n' } + 1
                        hits += "${f.name}:$line"
                    }
                }
            }
        assertTrue("存在小于 48dp 的可点区域: $hits", hits.isEmpty())
    }

    @Test
    fun 自定义容器点击有按钮语义() {
        var count = 0
        File(appDir(), "java/com/linnaspro/app").walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .forEach { f -> count += Regex("""\.asButton\(""").findAll(f.readText()).count() }
        assertTrue("至少 4 处图标/容器点击要挂 asButton() 语义,当前 $count", count >= 4)
    }

    @Test
    fun 启动图标五个密度成套存在() {
        val densities = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
        for (d in densities) {
            assertTrue("缺 mipmap-$d/ic_launcher.png", File(appDir(), "res/mipmap-$d/ic_launcher.png").isFile)
            assertTrue("缺 mipmap-$d/ic_launcher_round.png", File(appDir(), "res/mipmap-$d/ic_launcher_round.png").isFile)
            assertTrue("缺 mipmap-$d/ic_launcher_foreground.png", File(appDir(), "res/mipmap-$d/ic_launcher_foreground.png").isFile)
        }
    }

    @Test
    fun manifest指向mipmap图标且不再引用旧矢量图() {
        val man = read("AndroidManifest.xml")
        assertTrue("manifest 的 android:icon 应指向 @mipmap/ic_launcher", man.contains("android:icon=\"@mipmap/ic_launcher\""))
        assertTrue("manifest 应声明 android:roundIcon", man.contains("android:roundIcon=\"@mipmap/ic_launcher_round\""))
        assertTrue("manifest 不应再引用已删除的 ic_launcher_vec", !man.contains("ic_launcher_vec"))
    }

    @Test
    fun 自适应图标引用前景与背景色() {
        val xml = read("res/mipmap-anydpi-v26/ic_launcher.xml")
        assertTrue("自适应图标前景应为 @mipmap/ic_launcher_foreground", xml.contains("@mipmap/ic_launcher_foreground"))
        assertTrue("自适应图标背景应为 @color/ic_bg", xml.contains("@color/ic_bg"))
        assertTrue("应为 adaptive-icon", xml.contains("adaptive-icon"))
    }
}
