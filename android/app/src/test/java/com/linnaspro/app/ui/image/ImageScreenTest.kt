package com.linnaspro.app.ui.image

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 图片查看器顶栏（C1-b Compose chrome）的行为测试。
 *
 * 只测 chrome 这一层：文件名/计数显示、保存按钮按「是否网络图」置灰、几个动作回调是否接通。
 * 图片本体（自绘缩放 View + GIF Movie + 背景混色）仍留在 Activity/适配器里，需要真机看手感。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xxhdpi")
class ImageScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int) = ctx.getString(id)

    @Test
    fun showsNameAndIndex() {
        compose.setContentThemed {
            ImageTopBar(
                name = "IMG_2041.jpg",
                indexText = "3 / 12",
                canSave = true,
                favorite = false,
                onBack = {}, onSave = {}, onInfo = {}, onFav = {},
            )
        }
        compose.onNodeWithText("IMG_2041.jpg").assertExists()
        compose.onNodeWithText("3 / 12").assertExists()
    }

    @Test
    fun saveDisabledWhenNotNetworkImage() {
        compose.setContentThemed {
            ImageTopBar(
                name = "本地图片",
                indexText = "1 / 1",
                canSave = false,
                favorite = false,
                onBack = {}, onSave = {}, onInfo = {}, onFav = {},
            )
        }
        compose.onNodeWithContentDescription(str(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun saveEnabledForNetworkImage() {
        compose.setContentThemed {
            ImageTopBar(
                name = "a.jpg", indexText = "1 / 4", canSave = true, favorite = false,
                onBack = {}, onSave = {}, onInfo = {}, onFav = {},
            )
        }
        compose.onNodeWithContentDescription(str(R.string.action_save)).assertIsEnabled()
    }

    @Test
    fun actionsFireCallbacks() {
        var back = 0
        var save = 0
        var info = 0
        var fav = 0
        compose.setContentThemed {
            ImageTopBar(
                name = "a.jpg", indexText = "1 / 4", canSave = true, favorite = true,
                onBack = { back++ }, onSave = { save++ }, onInfo = { info++ }, onFav = { fav++ },
            )
        }
        compose.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        compose.onNodeWithContentDescription(str(R.string.action_save)).performClick()
        compose.onNodeWithContentDescription(str(R.string.action_detail)).performClick()
        compose.onNodeWithContentDescription(str(R.string.image_fav_added)).performClick()
        assertEquals(1, back)
        assertEquals(1, save)
        assertEquals(1, info)
        assertEquals(1, fav)
    }
}
