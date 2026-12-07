package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B16 性能护栏:#4 首帧懒装配、#21 去掉列表缩略图淡入。
 *
 * 这两条都是「看不见的性能」,肉眼与快照都测不出来,所以用源码结构断言钉住:
 * 谁把整页 setContent 挪回 onCreate、或者给滚动列表的缩略图重新加上 crossfade,
 * 这里立刻变红。
 */
class PerfLazyTest {

    private fun baseDir(): File {
        val candidates = listOf("src/main/java/com/linnaspro/app", "app/src/main/java/com/linnaspro/app", "../app/src/main/java/com/linnaspro/app")
        for (c in candidates) if (File(c).isDirectory) return File(c)
        error("找不到 src/main/java/com/linnaspro/app（cwd=${File(".").absolutePath}）")
    }

    private fun read(relative: String): String {
        val f = File(baseDir(), relative)
        assertTrue("缺少文件 $relative", f.isFile)
        return f.readText()
    }

    /** 截出某个函数体:从签名所在行起，按花括号配平。 */
    private fun functionBody(source: String, signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("找不到函数 $signature", start >= 0)
        val open = source.indexOf('{', start)
        assertTrue("函数 $signature 没有函数体", open >= 0)
        var depth = 0
        var i = open
        while (i < source.length) {
            val c = source[i]
            if (c == '{') depth++
            if (c == '}') {
                depth--
                if (depth == 0) return source.substring(open, i + 1)
            }
            i++
        }
        error("函数 $signature 的花括号没有配平")
    }

    @Test
    fun 切Tab时才装配页面() {
        val main = read("MainActivity.kt")
        assertTrue("MainActivity 应有 ensureTabBound()", main.contains("private fun ensureTabBound(tab: Tab)"))
        val body = functionBody(main, "private fun selectTabFor(tab: Tab)")
        assertTrue("selectTabFor 里必须先调用 ensureTabBound(tab)", body.contains("ensureTabBound(tab)"))
    }

    @Test
    fun 媒体与传输页不在onCreate里绑定() {
        val main = read("MainActivity.kt")
        val body = functionBody(main, "override fun onCreate(savedInstanceState: Bundle?)")
        assertFalse("onCreate 不应再 eager bind 媒体页", body.contains("MediaTabController(this).also"))
        assertFalse("onCreate 不应再 eager bind 传输页", body.contains("TransferTabController(this) { currentTab == R.id.tab_transfers }.also"))
        assertTrue("媒体页仍要有绑定入口", main.contains("mediaTab.bind(binding.root)"))
        assertTrue("传输页仍要有绑定入口", main.contains("transferTab.bind(binding.root)"))
    }

    @Test
    fun 首页与我的页首次进入才组合() {
        val main = read("MainActivity.kt")
        assertTrue("应有 composeHome()", main.contains("private fun composeHome()"))
        assertTrue("应有 composeMe()", main.contains("private fun composeMe()"))
        val setup = functionBody(main, "private fun setupV4Pages()")
        assertFalse("setupV4Pages 不应再 setContent（它只准备数据）", setup.contains("setContent"))
        assertTrue("首页组合应挪进 composeHome", functionBody(main, "private fun composeHome()").contains("setContent"))
        assertTrue("我的页组合应挪进 composeMe", functionBody(main, "private fun composeMe()").contains("setContent"))
    }

    @Test
    fun 滚动列表的缩略图不再淡入() {
        // 这些页面都是 RecyclerView / LazyGrid 里成片加载缩略图的地方，淡入会抢帧。
        val files = listOf(
            "ui/files/FilesList.kt",
            "ui/media/MediaScreen.kt",
            "ui/image/ImageFilmstrip.kt",
            "ui/player/PlayerSheets.kt",
            "ui/vault/VaultScreen.kt",
            "CollectionsActivity.kt",
            "SpaceActivity.kt",
        )
        for (f in files) {
            assertFalse("$f 的列表缩略图不应再 crossfade", read(f).contains("crossfade("))
        }
    }

    @Test
    fun 单张大图保留淡入() {
        // 详情页 / 大图浏览只有一张图，淡入不抢帧，属于有意保留的体验。
        assertTrue("文件详情页大图应保留淡入", read("ui/files/FileDetailPane.kt").contains("crossfade("))
        assertTrue("大图浏览应保留淡入", read("ImageActivity.kt").contains("crossfade("))
    }
}
