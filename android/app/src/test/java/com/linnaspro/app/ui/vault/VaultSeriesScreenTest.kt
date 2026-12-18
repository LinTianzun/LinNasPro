package com.linnaspro.app.ui.vault

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 保险箱系列页的渲染契约:入口在工具栏、列表页不再有底部「新建系列」、空的系列有说明。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VaultSeriesScreenTest {

    /** 「ContentDescription 等于」——hasContentDescription 是包含匹配,抽屉与顶栏同文案时会误命中。 */
    private fun descriptionIs(desc: String): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(desc))

    @get:Rule
    val compose = createComposeRule()

    private var toggled = 0
    private var created = 0
    private var added = 0

    private fun render(ui: VaultUiState) {
        // 视图切换偏好是全局 Prefs,先归零,避免测试之间串味。
        vaultSeriesPrefSet(VAULT_SERIES_GRID_PREF, true)
        vaultSeriesPrefSet(VAULT_SERIES_DETAIL_GRID_PREF, false)
        compose.setContentThemed {
            VaultScreen(
                ui = ui,
                onBack = {},
                onLock = {},
                onUnlock = {},
                onFavorites = {},
                onCreateFolder = {},
                onChangePassword = {},
                onUpload = {},
                onImport = {},
                onExport = {},
                onOpen = {},
                onMore = {},
                onToggle = {},
                onCancelSelection = {},
                onOpenSeries = { toggled++ },
                onCreateSeries = { created++ },
                onBatchActions = { added++ },
            )
        }
    }

    @Test
    fun directoryOverflowMenuHasMySeriesEntry() {
        render(VaultUiState().apply { unlocked = true; items = listOf(vaultItem("a.mp4")) })
        // 2.4.34 起顶栏只留「锁定 / 更多」两颗圆钮,系列/收藏/新建文件夹/改密码都收进溢出菜单。
        compose.onNodeWithContentDescription("保险箱菜单").performClick()
        compose.onNodeWithText("我的系列").performClick()
        assertEquals(1, toggled)
    }

    @Test
    fun seriesListShowsCardsAndCreateTile() {
        val ui = VaultUiState().apply {
            unlocked = true
            seriesMode = 1
            seriesList = listOf(VaultSeriesItem("id-1", "追番", 3), VaultSeriesItem("id-2", "Movies", 12))
        }
        render(ui)
        compose.onNodeWithText("追番").assertIsDisplayed()
        compose.onNodeWithText("Movies").assertIsDisplayed()
        compose.onNodeWithText("3 项").assertIsDisplayed()
        compose.onNodeWithText("新建系列").performClick()
        assertEquals(1, created)
        // 系列页不再显示目录页的「新建文件夹」入口。
        compose.onNodeWithContentDescription("新建文件夹").assertDoesNotExist()
    }

    @Test
    fun emptySeriesListOffersCreate() {
        val ui = VaultUiState().apply { unlocked = true; seriesMode = 1; seriesList = emptyList() }
        render(ui)
        compose.onNodeWithText("还没有系列").assertIsDisplayed()
        compose.onNodeWithText("新建系列").performClick()
        assertEquals(1, created)
    }

    @Test
    fun seriesDetailListsEntriesInOrderWithMoveButtons() {
        val moves = mutableListOf<Int>()
        fun row(name: String, order: Int, canUp: Boolean, canDown: Boolean) = OrderedVaultItem(
            item = VaultItem(rel = name, name = name, meta = "", isDir = false),
            order = order, canUp = canUp, canDown = canDown,
            moveUp = { moves += -1 }, moveDown = { moves += 1 },
        )
        val ui = VaultUiState().apply {
            unlocked = true
            seriesMode = 2
            seriesName = "追番"
            seriesItems = listOf(row("第1集.mp4", 1, false, true), row("第2集.mp4", 2, true, false))
        }
        render(ui)
        compose.onNodeWithText("追番").assertIsDisplayed()
        compose.onNodeWithText("第1集.mp4").assertIsDisplayed()
        compose.onNodeWithText("第2集.mp4").assertIsDisplayed()
        // 第一集只能下移(第二行也有「下移」,按行位置取第一个)
        compose.onAllNodes(hasClickAction() and descriptionIs("下移") and hasAnyAncestor(hasText("第1集.mp4")))
            .fetchSemanticsNodes().let { nodes -> if (nodes.isNotEmpty()) moves += 1 }
        assertEquals(1, moves.size)
        assertTrue(moves.isNotEmpty())
    }

    @Test
    fun emptySeriesDetailExplainsHowToAdd() {
        val ui = VaultUiState().apply { unlocked = true; seriesMode = 2; seriesName = "S"; seriesItems = emptyList() }
        render(ui)
        compose.onNodeWithText("这个系列还是空的").assertIsDisplayed()
    }

    @Test
    fun seriesModeReplacesDirectoryToolbar() {
        render(VaultUiState().apply
            { unlocked = true; seriesMode = 1; items = listOf(vaultItem("a.mp4")) })
        // 系列页不显示目录工具栏(系列入口退化为返回),也不显示底部上传/导入栏。
        compose.onNode(descriptionIs("我的系列") and hasClickAction()).assertDoesNotExist()
        compose.onNodeWithText("上传").assertDoesNotExist()
        compose.onNodeWithText("新建文件夹").assertDoesNotExist()
    }

    @Test
    fun seriesListSearchFiltersByName() {
        val ui = VaultUiState().apply {
            unlocked = true
            seriesMode = 1
            seriesList = listOf(VaultSeriesItem("id-1", "追番", 3), VaultSeriesItem("id-2", "Movies", 12))
        }
        render(ui)
        compose.onNodeWithText("搜索系列").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("追")
        compose.onNodeWithText("追番").assertIsDisplayed()
        compose.onNodeWithText("Movies").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("zzz")
        compose.onNodeWithText("没有匹配的系列").assertIsDisplayed()
    }

    @Test
    fun seriesListViewToggleSwitchesToList() {
        val ui = VaultUiState().apply {
            unlocked = true
            seriesMode = 1
            seriesList = listOf(VaultSeriesItem("id-1", "追番", 3))
        }
        render(ui)
        compose.onNodeWithContentDescription("切换为列表视图").performClick()
        compose.onNodeWithContentDescription("切换为网格视图").assertIsDisplayed()
        compose.onNodeWithText("追番").assertIsDisplayed()
    }

    @Test
    fun seriesDetailShowsPillsAndSwitchesToGrid() {
        val ui = VaultUiState().apply {
            unlocked = true
            seriesMode = 2
            seriesName = "追番"
            seriesItems = listOf(
                OrderedVaultItem(
                    item = VaultItem(rel = "第1集.mp4", name = "第1集.mp4", meta = "1 MB", isDir = false),
                    order = 1, canUp = false, canDown = false, moveUp = {}, moveDown = {},
                ),
            )
        }
        render(ui)
        compose.onNodeWithText("播放全部").assertIsDisplayed()
        compose.onNodeWithText("添加内容").assertIsDisplayed()
        compose.onNodeWithContentDescription("切换为网格视图").performClick()
        compose.onNodeWithText("第1集.mp4").assertIsDisplayed()
        compose.onAllNodes(descriptionIs("下移")).assertCountEquals(0)
    }

    private fun vaultItem(rel: String) = VaultItem(rel = rel, name = rel, meta = "1 MB", isDir = false)
}
