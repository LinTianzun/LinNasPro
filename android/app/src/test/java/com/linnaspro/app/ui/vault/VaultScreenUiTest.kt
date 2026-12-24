package com.linnaspro.app.ui.vault

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsDisplayed
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * i18n-4a:保险箱界面文案改为资源驱动后,固定住「锁定态」的中文渲染 ——
 * 任何一处退回硬编码英文/漏改词条,这里都会先失败。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VaultScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun render(ui: VaultUiState, path: String = "") {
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
                onBatchActions = {},
                path = path,
            )
        }
    }

    @Test
    fun `锁定态显示保险箱标题与解锁按钮`() {
        render(VaultUiState())
        compose.onNodeWithText("保险箱").assertIsDisplayed()
        compose.onNodeWithText("保险箱已锁定").assertIsDisplayed()
        compose.onNodeWithText("解锁保险箱").assertIsDisplayed()
    }

    @Test
    fun `解锁后显示空状态提示`() {
        val ui = VaultUiState().apply {
            unlocked = true
            empty = true
        }
        render(ui)
        compose.onNodeWithText("保险箱是空的").assertIsDisplayed()
        compose.onNodeWithText("上传").assertIsDisplayed()
        compose.onNodeWithText("导入").assertIsDisplayed()
        compose.onNodeWithText("导出").assertIsDisplayed()
    }

    @Test
    fun `子目录搜索无结果时保留返回上级并显示空结果提示`() {
        val ui = VaultUiState().apply {
            unlocked = true
            items = listOf(
                VaultItem(rel = "..", name = "..", meta = "", isDir = true, up = true),
                VaultItem(rel = "docs", name = "docs", meta = "", isDir = true),
            )
        }
        render(ui, path = "docs")
        compose.onNodeWithTag("vault-search-input").performTextInput("zzz")
        compose.onNodeWithText("没有匹配的文件").assertIsDisplayed()
        // 「.. 返回上级」行必须仍在,不能被空结果提示顶掉。
        compose.onNodeWithText("..").assertIsDisplayed()
    }
}
