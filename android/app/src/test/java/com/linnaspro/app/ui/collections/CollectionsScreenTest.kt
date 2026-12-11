package com.linnaspro.app.ui.collections

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.Collection
import com.linnaspro.app.CollectionEntry
import com.linnaspro.app.Entry
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * C1:合集页 Compose 版的渲染契约。
 *
 * 只断言「状态 → 可见内容」与回调，不碰网络与缩略图（列表卡片在没有可作封面的文件时走图标分支）。
 */
@RunWith(RobolectricTestRunner::class)
class CollectionsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun collection(id: String, name: String, entries: Int) = Collection(
        id = id,
        name = name,
        createdAt = 0L,
        updatedAt = 1_700_000_000_000L,
        entries = (1..entries).map { CollectionEntry(vpath = "/lib1/$name/$it.mp4", name = "$it.mp4", isDir = false, addedAt = 0L) },
    )

    private fun media(name: String) = Entry(name = name, isDir = false, size = 1024L, modTime = 0L, vpath = "/lib1/media/$name")

    @Test
    fun emptyListShowsEmptyState() {
        compose.setContentThemed {
            CollectionsListScreen(
                collections = emptyList(),
                loading = false,
                updatedLabel = { "" },
                thumbUrl = { "" },
                onOpen = {},
                onLongPress = {},
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.ui_no_collections_yet)).assertIsDisplayed()
    }

    @Test
    fun cardsRenderNameAndMeta() {
        compose.setContentThemed {
            CollectionsListScreen(
                collections = listOf(collection("c1", "旅行", 2)),
                loading = false,
                updatedLabel = { "刚刚" },
                thumbUrl = { "" },
                onOpen = {},
                onLongPress = {},
            )
        }
        compose.onNodeWithText("旅行").assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.ui_collection_meta_fmt, 2, "刚刚")).assertIsDisplayed()
    }

    @Test
    fun cardTapOpensCollection() {
        var opened: String? = null
        compose.setContentThemed {
            CollectionsListScreen(
                collections = listOf(collection("c1", "旅行", 1)),
                loading = false,
                updatedLabel = { "" },
                thumbUrl = { "" },
                onOpen = { opened = it.id },
                onLongPress = {},
            )
        }
        compose.onNodeWithText("旅行").performClick()
        assertEquals("c1", opened)
    }

    @Test
    fun detailEmptyShowsKindHint() {
        compose.setContentThemed {
            CollectionDetailScreen(
                media = emptyList(),
                currentType = "video",
                loading = false,
                typeLabel = { "视频" },
                thumbUrl = { "" },
                onTypeChange = {},
                onPlayAll = {},
                onOpen = {},
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.ui_no_media_kind_fmt, "视频")).assertIsDisplayed()
    }

    @Test
    fun detailRendersMediaAndTypeSwitch() {
        var picked: String? = null
        compose.setContentThemed {
            CollectionDetailScreen(
                media = listOf(media("a.mp4")),
                currentType = "video",
                loading = false,
                typeLabel = { "视频" },
                thumbUrl = { "" },
                onTypeChange = { picked = it },
                onPlayAll = {},
                onOpen = {},
            )
        }
        compose.onNodeWithText("a.mp4").assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.kind_image)).performClick()
        assertEquals("image", picked)
    }
}
