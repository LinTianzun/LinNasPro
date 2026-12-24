package com.linnaspro.app.snapshot

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.linnaspro.app.Entry
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.doc.NovelChip
import com.linnaspro.app.ui.doc.NovelDrawerPanel
import com.linnaspro.app.ui.doc.NovelEntryCard
import com.linnaspro.app.ui.doc.NovelFieldLabel
import com.linnaspro.app.ui.doc.NovelShelfScreen
import com.linnaspro.app.ui.doc.novelColors
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P1 浅色主题截图基线:入口卡 / 书架 / 抽屉跟随项目十套主题(light、mono、warm、lilac、blush)。
 * 书架里打开书籍后的四套阅读主题不在此列(由 NovelReader 自己的快照/单测覆盖)。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class NovelThemeSnapshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val lightKeys = listOf("light", "mono", "warm", "lilac", "blush")

    @Composable
    private fun Themed(key: String, content: @Composable () -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val themedCtx = ContextThemeWrapper(app, ThemeStore.all.first { it.key == key }.style)
        CompositionLocalProvider(LocalContext provides themedCtx) {
            LinNasTheme { content() }
        }
    }

    private val sampleEntries = listOf(
        Entry(
            name = "帝尊.txt", isDir = false, size = 8_621_090, modTime = 0,
            vpath = "/lib1/小说/帝尊.txt",
        ),
        Entry(
            name = "雪中悍刀行.txt", isDir = false, size = 11_204_300, modTime = 0,
            vpath = "/lib1/小说/雪中悍刀行.txt",
        ),
        Entry(
            name = "剑来.txt", isDir = false, size = 9_980_000, modTime = 0,
            vpath = "/lib1/小说/剑来.txt",
        ),
        Entry(name = "说明.md", isDir = false, size = 1024, modTime = 0, vpath = "/lib1/小说/说明.md"),
    )

    @Test
    fun novelEntryCardFollowsLightThemes() {
        var key by mutableStateOf(lightKeys.first())
        compose.setContent {
            Themed(key) {
                val colors = novelColors()
                Box(Modifier.fillMaxSize().background(colors.bg).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NovelEntryCard(bookCount = 3, booklistCount = 2, onClick = {})
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NovelChip("全部", selected = true, onClick = {}, colors = colors)
                            NovelChip("在读", selected = false, onClick = {}, colors = colors)
                            NovelChip("已完", selected = false, onClick = {}, colors = colors)
                        }
                    }
                }
            }
        }
        for (theme in lightKeys) {
            key = theme
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("src/test/snapshots/novel_entry_$theme.png")
        }
    }

    @Test
    fun novelShelfFollowsLightThemes() {
        var key by mutableStateOf(lightKeys.first())
        compose.setContent {
            Themed(key) {
                NovelShelfScreen(
                    load = { sampleEntries },
                    openBook = {},
                    onBack = {},
                )
            }
        }
        for (theme in lightKeys) {
            key = theme
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("帝尊", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("src/test/snapshots/novel_shelf_$theme.png")
        }
    }

    @Test
    fun novelDrawerPanelFollowsLightThemes() {
        var key by mutableStateOf(lightKeys.first())
        compose.setContent {
            Themed(key) {
                val colors = novelColors()
                Box(Modifier.fillMaxSize().background(colors.bg)) {
                    NovelDrawerPanel(
                        title = "导入小说",
                        onDismiss = {},
                        colors = colors,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        NovelFieldLabel("选择导入方式", colors)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NovelChip("本地 TXT", selected = true, onClick = {}, colors = colors)
                            NovelChip("从文件夹选择", selected = false, onClick = {}, colors = colors)
                        }
                        Spacer(Modifier.height(14.dp))
                        NovelFieldLabel("已选书籍", colors)
                        Text(
                            text = "帝尊.txt · 8.2 MB",
                            color = colors.text,
                            fontSize = LinNasType.BODY.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Text(
                            text = "将加入当前书架，可在书架中继续阅读。",
                            color = colors.dim,
                            fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
        for (theme in lightKeys) {
            key = theme
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("src/test/snapshots/novel_drawer_$theme.png")
        }
    }
}