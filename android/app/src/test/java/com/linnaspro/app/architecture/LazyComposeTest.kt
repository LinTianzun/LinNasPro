package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 评审 #4「首帧前把所有页面的 ComposeView 都组合一遍」的护栏(2026-12-07 起):
 *
 * 1. 首页 / 媒体页 / 传输页 / 我的页只在第一次进入对应 Tab 时才组合(MainActivity.ensureTabBound);
 * 2. 文件页右栏详情只在小屏以外(双栏)才装配,单栏手机首帧不为它付组合代价;
 * 3. 传输页 1Hz 轮询只在传输 Tab 前台运行。
 *
 * 这些行为靠「源码里该有的判断还在」来锁——真要改实现就同步改这里,别让懒装配被悄悄改回全量装配。
 */
class LazyComposeTest {

    private fun readMain(rel: String): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        for (step in 0 until 6) {
            for (candidate in listOf("app/src/main", "android/app/src/main")) {
                val f = File(dir, "$candidate/$rel")
                if (f.isFile) return f.readText()
            }
            dir = dir.parentFile ?: break
        }
        throw AssertionError("cannot locate src/main/$rel (cwd=${File(".").absolutePath})")
    }

    @Test
    fun 首页与媒体与传输与我的页都是首次进入才组合() {
        val main = readMain("java/com/linnaspro/app/MainActivity.kt")
        assertTrue(
            "ensureTabBound 应该按 Tab 懒装配",
            main.contains("private fun ensureTabBound(tab: Tab)") &&
                main.contains("if (!homeComposed) { homeComposed = true; composeHome() }") &&
                main.contains("if (!mediaTabBound) { mediaTabBound = true; mediaTab.bind(binding.root) }") &&
                main.contains("if (!transferTabBound) { transferTabBound = true; transferTab.bind(binding.root) }") &&
                main.contains("if (!meComposed) { meComposed = true; composeMe() }"),
        )
        // onCreate 里不能再直接组合这四页(媒体/传输的 bind 只能在 ensureTabBound 里出现一次)。
        val onCreate = main.substringAfter("override fun onCreate(savedInstanceState: Bundle?)")
            .substringBefore("override fun onNewIntent")
        assertTrue("onCreate 不应直接调 composeHome()", !onCreate.contains("composeHome()"))
        assertTrue("onCreate 不应直接调 composeMe()", !onCreate.contains("composeMe()"))
        assertTrue("onCreate 不应直接 mediaTab.bind", !onCreate.contains("mediaTab.bind("))
        assertTrue("onCreate 不应直接 transferTab.bind", !onCreate.contains("transferTab.bind("))
    }

    @Test
    fun 文件页详情栏只在双栏时才装配() {
        val fileTab = readMain("java/com/linnaspro/app/ui/tabs/FileTabController.kt")
            .replace("internal lateinit var ", "private lateinit var ")
            .replace("internal var ", "private var ")
            .replace("internal val ", "private val ")
            .replace("internal fun ", "private fun ")
        val bind = fileTab.substringAfter("fun bind(root: View) {").substringBefore("\n    }")
        assertTrue(
            "bind() 里不应再直接 installDetailPane()(那是首帧浪费)",
            !bind.contains("installDetailPane()"),
        )
        assertTrue(
            "需要有 ensureDetailPane() 作为唯一装配入口",
            fileTab.contains("private fun ensureDetailPane()") &&
                fileTab.contains("if (detailPaneInstalled) return"),
        )
        assertTrue(
            "setDualPane(true) 才装配详情栏",
            fileTab.contains("if (enabled) ensureDetailPane() else clearDetail()"),
        )
        assertTrue(
            "双栏里选中文件前也要保证详情栏已装配",
            fileTab.contains("private fun selectForDetail(e: Entry, vp: String) {\n        ensureDetailPane()"),
        )
    }

    @Test
    fun 传输页轮询只在传输Tab前台运行() {
        val fileTab = readMain("java/com/linnaspro/app/ui/tabs/TransferTabController.kt")
        assertTrue(
            "poller 必须用 polling 闸门挡住后台唤醒",
            fileTab.contains("private var polling = false") && fileTab.contains("if (!polling) return"),
        )
        val main = readMain("java/com/linnaspro/app/MainActivity.kt")
        assertTrue(
            "只在传输 Tab 前台启动轮询",
            main.contains("if (tab == Tab.Transfers) transferTab.startPolling() else transferTab.stopPolling()"),
        )
    }
}
