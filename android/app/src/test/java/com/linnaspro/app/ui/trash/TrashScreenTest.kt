package com.linnaspro.app.ui.trash

import android.content.Context
import android.content.res.Resources
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.Library
import com.linnaspro.app.R
import com.linnaspro.app.TrashItem
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** B③-6 / 回收站重绘:行副标题、原位置、剩余天数与提示文案(i18n-3 起文案走资源)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrashScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val resources: Resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun item(origPath: String = "/data/media/movies/a.mkv"): TrashItem = TrashItem(
        id = "t1",
        name = "a.mkv",
        origPath = origPath,
        libId = "lib1",
        size = 2048,
        modTime = 0,
        isDir = false,
        trashedAt = 1_700_000_000_000L,
    )

    @Test
    fun metaHasOriginDateAndRemainingDays() {
        val meta = trashMetaLabel(resources, origin = "影音库/movies", trashedAt = 1_700_000_000_000L, remainingDays = 12)
        assertTrue(meta.startsWith("影音库/movies"))
        assertTrue(meta.contains("删除于"))
        assertTrue(meta.contains("剩 12 天"))
        assertEquals(2, meta.count { it == '·' })
    }

    @Test
    fun metaFallsBackWhenTrashedAtMissing() {
        val meta = trashMetaLabel(resources, origin = "影音库", trashedAt = 0L, remainingDays = 30)
        assertTrue(meta.contains("未知"))
        assertTrue(meta.contains("剩 30 天"))
    }

    @Test
    fun metaShowsKeepForeverAndDueCleanupInsteadOfCountdown() {
        val forever = trashMetaLabel(
            resources,
            origin = "影音库",
            trashedAt = 1_700_000_000_000L,
            remainingDays = 0,
            keepForever = true,
        )
        assertTrue(forever.contains("长期保留"))
        assertFalse(forever.contains("剩"))
        val expired = trashMetaLabel(resources, origin = "影音库", trashedAt = 1_700_000_000_000L, remainingDays = 0)
        assertTrue(expired.contains("即将清理"))
        assertFalse(expired.contains("剩 0 天"))
    }

    @Test
    fun tierFollowsRetentionWindowsAndZeroMeansCalm() {
        val now = 1_700_000_000_000L
        assertEquals(TrashTier.CALM, trashTier(now - 2 * 86_400_000L, 30, now))
        assertEquals(TrashTier.SOON, trashTier(now - 28 * 86_400_000L, 30, now))
        assertEquals(TrashTier.URGENT, trashTier(now - 29 * 86_400_000L - 12 * 3_600_000L, 30, now))
        assertEquals(TrashTier.EXPIRED, trashTier(now - 31 * 86_400_000L, 30, now))
        // 保留期 0 = 不自动清理,不应制造紧迫感
        assertEquals(TrashTier.CALM, trashTier(now - 400 * 86_400_000L, 0, now))
        assertEquals(TrashTier.CALM, trashTier(0L, 30, now))
    }

    @Test
    fun filterByLibraryAndTimeRange() {
        val now = 1_700_000_000_000L
        val old = item().copy(id = "old", trashedAt = now - 10 * 86_400_000L)
        val recent = item().copy(id = "recent", libId = "lib2", trashedAt = now - 2 * 86_400_000L)
        val fresh = item().copy(id = "fresh", trashedAt = now - 2 * 86_400_000L)
        val all = listOf(old, recent, fresh)

        assertEquals(listOf("old", "recent", "fresh"), trashFiltered(all, "", TrashTimeRange.ALL, now).map { it.id })
        assertEquals(listOf("recent", "fresh"), trashFiltered(all, "", TrashTimeRange.DAYS7, now).map { it.id })
        assertEquals(listOf("recent"), trashFiltered(all, "lib2", TrashTimeRange.DAYS7, now).map { it.id })
        assertEquals(listOf("fresh"), trashFiltered(all, "lib1", TrashTimeRange.DAYS7, now).map { it.id })
        // 删除时间未知的条目只在「全部时间」下可见
        val unknown = item().copy(id = "unknown", trashedAt = 0L)
        assertTrue(trashFiltered(listOf(unknown), "", TrashTimeRange.DAYS7, now).isEmpty())
        assertEquals(1, trashFiltered(listOf(unknown), "", TrashTimeRange.ALL, now).size)
    }

    @Test
    fun bucketsSummarizeCountSizeAndTiers() {
        val now = 1_700_000_000_000L
        val rows = listOf(
            item().copy(id = "calm", size = 100, trashedAt = now - 2 * 86_400_000L),
            item().copy(id = "soon", size = 200, trashedAt = now - 28 * 86_400_000L),
            item().copy(id = "expired", size = 300, trashedAt = now - 40 * 86_400_000L),
        )
        val buckets = trashBuckets(rows, 30, now)
        assertEquals(3, buckets.count)
        assertEquals(600L, buckets.sizeBytes)
        assertEquals(1, buckets.calm)
        assertEquals(1, buckets.soon)
        assertEquals(0, buckets.urgent)
        assertEquals(1, buckets.expired)
        assertEquals(2, buckets.expiring)
        // 不自动清理:全部归 calm,不出现「即将到期」
        val forever = trashBuckets(rows, 0, now)
        assertEquals(3, forever.calm)
        assertEquals(0, forever.expiring)
    }

    @Test
    fun libOptionsOnlyListsLibrariesWithTrash() {
        val libs = listOf(Library(id = "lib1", name = "影音库", path = "/a"), Library(id = "lib2", name = "备份库", path = "/b"))
        val rows = listOf(item(), item().copy(id = "t2", libId = "lib2"))
        val opts = trashLibOptions(rows, libs)
        assertEquals(listOf(TrashLibOption("lib1", "影音库"), TrashLibOption("lib2", "备份库")), opts)
        assertEquals(listOf(TrashLibOption("lib9", "lib9")), trashLibOptions(listOf(item().copy(libId = "lib9")), libs))
    }

    @Test
    fun filterEmptyStateShowsClearAction() {
        val state = TrashUiState().apply {
            totalCount = 3
            noMatch = true
            libFilter = "lib1"
            timeFilter = TrashTimeRange.DAYS7
        }
        var cleared = false
        compose.setContentThemed {
            TrashScreen(
                state = state,
                onBack = {},
                onEmpty = {},
                onRowMore = {},
                onClearFilters = { cleared = true },
            )
        }
        val clear = resources.getString(R.string.trash_filter_clear)
        scrollTo(hasText(clear))
        compose.onNodeWithText(clear).performClick()
        assertTrue(cleared)
    }

    @Test
    fun overviewCardShowsSummaryCountAndStats() {
        val state = TrashUiState().apply {
            buckets = TrashBuckets(count = 2, sizeBytes = 2048, calm = 1, soon = 1)
        }
        renderTrash(state)
        compose.onNodeWithText(resources.getString(R.string.trash_summary_count, 2)).assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.trash_summary_expiring, 1)).assertIsDisplayed()
    }

    @Test
    fun remainingDaysCountsDownAndNeverNegative() {
        val now = 1_700_000_000_000L
        assertEquals(30, trashRemainingDays(now, 30, now))
        assertEquals(27, trashRemainingDays(now - 3 * 86_400_000L, 30, now))
        assertEquals(0, trashRemainingDays(now - 40 * 86_400_000L, 30, now))
        // 删除时间未知时按整段保留期算
        assertEquals(30, trashRemainingDays(0L, 30, now))
    }

    @Test
    fun originUsesLibraryNameAndRelativeDir() {
        val lib = Library(id = "lib1", name = "影音库", path = "/data/media")
        assertEquals("影音库/movies", trashOriginLabel(item(), lib, "未知位置"))
        assertEquals("影音库", trashOriginLabel(item("/data/media/a.mkv"), lib, "未知位置"))
        // 拿不到库时退回物理路径的父目录名
        assertEquals("movies", trashOriginLabel(item(), null, "未知位置"))
        assertEquals("未知位置", trashOriginLabel(item("/"), null, "未知位置"))
    }

    @Test
    fun hintReflectsCount() {
        assertEquals("回收站是空的", trashHintText(resources, 0))
        assertEquals("共 3 个已删除条目", trashHintText(resources, 3))
    }

    @Test
    fun stateStartsAtServerDefaults() {
        val state = TrashUiState()
        assertEquals(30, state.retentionDays)
        assertEquals(emptyList<TrashRow>(), state.rows)
        assertEquals(false, state.empty)
        assertFalse(state.readOnly)
    }

    // ---- E2:回收站的「清空」是整库写操作,只读账号(role=viewer)不应看到它 ----

    private fun renderTrash(state: TrashUiState) {
        compose.setContentThemed {
            TrashScreen(
                state = state,
                onBack = {},
                onEmpty = {},
                onRowMore = {},
            )
        }
    }

    /** 回收站是 LazyColumn:页脚动作若在首屏之外不会被组合,先滚到目标节点。 */
    private fun scrollTo(matcher: SemanticsMatcher) {
        compose.onNode(hasScrollAction()).performScrollToNode(matcher)
    }

    @Test
    fun writableAccountSeesEmptyTrashAction() {
        renderTrash(TrashUiState())

        val emptyTrash = resources.getString(R.string.ui_empty_recycle_bin)
        scrollTo(hasText(emptyTrash))
        compose.onNodeWithText(emptyTrash).assertIsDisplayed()
    }

    /**
     * 当前 `TrashScreen` 的只读门控只覆盖「行内恢复」(见 `TrashScreen.kt:365`),
     * 页脚 `FooterActions` 仍无条件渲染恢复全部 / 清空(见 `TrashScreen.kt:431-473`)。
     * 生产代码补上 `readOnly` 门控后删掉 @Ignore 即生效。
     */
    @Test
    fun readOnlyAccountHidesEmptyTrashAction() {
        renderTrash(TrashUiState().apply { readOnly = true })

        // 只读账号下页脚整体不渲染:先滚到底部说明,再断言两个动作都不存在
        scrollTo(hasText(resources.getString(R.string.trash_note)))
        compose.onAllNodesWithText(resources.getString(R.string.ui_empty_recycle_bin))
            .assertCountEquals(0)
        compose.onAllNodesWithText(resources.getString(R.string.trash_restore_all))
            .assertCountEquals(0)
    }
}
