package com.linnaspro.app.ui.testkit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import android.view.ContextThemeWrapper
import com.linnaspro.app.Entry
import com.linnaspro.app.ListRow
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Compose 页面级测试的共用底座（2026-12-11 建立）。
 *
 * 之前每个 UI 测试各自 `createComposeRule()` + `setContent { ... }`，于是：
 *  - 有的没套主题，颜色取到 fallback，断言到的颜色和真机不一致；
 *  - 有的自己造 Entry/ListRow，字段默认值各不相同；
 *  - 涉及协程的页面各写一遍 Dispatchers.setMain，容易漏 resetMain 污染别的用例。
 *
 * 新写页面级测试请用这里的 [LinNasTestTheme] / [MainDispatcherRule] / [Fixtures]。
 */
object Fixtures {

    /** 一个普通文件行（默认 2KB、固定 mtime，快照/断言稳定）。 */
    fun file(name: String = "电影.mp4", size: Long = 2048L): ListRow.FileRow =
        ListRow.FileRow(Entry(name = name, isDir = false, size = size, modTime = 1_700_000_000_000L))

    /** 一个目录行。 */
    fun dir(name: String = "剧集"): ListRow.FileRow =
        ListRow.FileRow(Entry(name = name, isDir = true, size = 0L, modTime = 0L))

    /** 一组文件 + 目录，用于列表页。 */
    fun rows(): List<ListRow> = listOf(file(), dir())
}

/**
 * 把内容包进真实的 LinNas 主题（读取 [ThemeStore] 里某个主题的 style 属性），
 * 并对齐真机的底色，避免不同测试的宿主窗口背景影响截图与颜色断言。
 */
@Composable
fun LinNasTestTheme(
    themeKey: String = ThemeStore.all.first().key,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val themed = remember(themeKey, ctx) { wrapInTheme(ctx, themeKey) }
    CompositionLocalProvider(LocalContext provides themed) {
        LinNasTheme {
            Box(Modifier.fillMaxSize().background(LocalLinNasColors.current.ink)) {
                content()
            }
        }
    }
}

/** `composeRule.setContentThemed { }` 的快捷写法。 */
fun ComposeContentTestRule.setContentThemed(
    themeKey: String = ThemeStore.all.first().key,
    content: @Composable () -> Unit,
) = setContent { LinNasTestTheme(themeKey, content) }

/**
 * 把 `Dispatchers.Main` 换成测试调度器，并在用例结束后复位。
 * 用法：`@get:Rule val main = MainDispatcherRule()`。
 */
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }

    /** 方便在用例里拿到 application context。 */
    val context: Context get() = ApplicationProvider.getApplicationContext()
}

/** 把宿主 context 包成某个主题的 context（独立成函数，避免 remember 里直接构造引起 lint 误判）。 */
private fun wrapInTheme(ctx: Context, themeKey: String): Context {
    val key = ThemeStore.all.firstOrNull { it.key == themeKey } ?: ThemeStore.all.first()
    return ContextThemeWrapper(ctx, key.style)
}
