package com.linnaspro.app.snapshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.vault.OrderedVaultItem
import com.linnaspro.app.ui.vault.VaultItem
import com.linnaspro.app.ui.vault.VaultScreen
import com.linnaspro.app.ui.vault.VaultUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 保险箱页面观感快照(临时,用于人工对比顶栏/面包屑/卡片排版)。
 * 只画纯 Compose 部分,不依赖真实网络与缩略图。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class VaultLookSnapshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun rows(): List<VaultItem> = listOf(
        VaultItem("影片/", "影片", "", true),
        VaultItem("照片/", "照片", "", true),
        VaultItem("家庭录像.mp4", "家庭录像.mp4", "1.2 GB", false),
        VaultItem("旅行.mov", "旅行.mov", "860 MB", false),
        VaultItem("合同.pdf", "合同.pdf", "2.4 MB", false),
        VaultItem("清单.xlsx", "清单.xlsx", "18 KB", false),
    )

    private fun screen(state: VaultUiState, path: String = "") {
        compose.setContent {
            LinNasTheme {
                VaultScreen(
                    ui = state,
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
                    onBatchActions = {},
                    path = path,
                    onNavigatePath = {},
                    onOpenSeries = {},
                    onCreateSeries = {},
                    onSeriesOpen = {},
                    onSeriesMore = {},
                    onSeriesEntryOpen = {},
                    onSeriesEntryLongPress = {},
                    onSeriesEntryMore = {},
                    onSeriesDrillTo = {},
                )
            }
        }
    }

    @Test
    fun vaultRoot() {
        val st = VaultUiState().apply {
            unlocked = true
            items = rows()
        }
        screen(st)
        compose.onRoot().captureRoboImage("build/vault-preview/root.png")
    }

    @Test
    fun vaultNested() {
        val st = VaultUiState().apply {
            unlocked = true
            items = listOf(VaultItem("影片/..", "..", "", true, up = true)) + rows().drop(2)
        }
        screen(st, path = "影片/第一季")
        compose.onRoot().captureRoboImage("build/vault-preview/nested.png")
    }

    @Test
    fun seriesDrill() {
        val st = VaultUiState().apply {
            unlocked = true
            seriesMode = 2
            seriesName = "周末电影"
            seriesDrill = "4K/动作"
            seriesItems = listOf(
                OrderedVaultItem(VaultItem("4K/动作/..", "..", "", true, up = true), 0, false, false, {}, {}),
                OrderedVaultItem(VaultItem("4K/动作/沙丘.mp4", "沙丘.mp4", "3.1 GB", false), 1, true, true, {}, {}),
                OrderedVaultItem(VaultItem("4K/动作/信条.mp4", "信条.mp4", "2.8 GB", false), 2, true, false, {}, {}),
            )
        }
        screen(st)
        compose.onRoot().captureRoboImage("build/vault-preview/series.png")
    }
}
