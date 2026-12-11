package com.linnaspro.app.ui.storage

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 存储分析页(Compose)的渲染契约:快照 → 各分区都出得来。 */
@RunWith(RobolectricTestRunner::class)
class StorageScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun page() = StoragePage(
        summary = JSONObject("""{"totalBytes":1000,"freeBytes":400,"fileCount":12}"""),
        disks = JSONObject("""{"disks":[{"name":"C:","total":1000,"free":400}]}"""),
        large = JSONObject("""{"items":[{"name":"big.mkv","path":"/lib1/big.mkv","size":500}],"total":1,"totalSize":500}"""),
        dup = JSONObject("""{"groups":[],"wastedBytes":0}"""),
        patrol = JSONObject("""{"running":false}"""),
        history = JSONObject("""{"runs":[]}"""),
        rules = JSONObject("""{"rules":[]}"""),
        jobs = JSONObject("""{"jobs":[]}"""),
        trend = JSONObject("""{"points":[]}"""),
        kinds = JSONObject("""{"kinds":[]}"""),
    )

    @Test
    fun sectionsRenderForFullSnapshot() {
        compose.setContentThemed {
            StorageScreen(
                page = page(),
                canOrganize = false,
                scanning = false,
                onOpenTrash = {},
                onShowFile = {},
                onScanDup = {},
                onShowDupGroups = {},
            )
        }
        listOf(
            R.string.storage_section_dup,
            R.string.storage_section_patrol,
            R.string.storage_cleanup_section,
        ).forEach { id ->
            val nodes = compose.onAllNodesWithText(ctx.getString(id)).fetchSemanticsNodes()
            org.junit.Assert.assertTrue("分区「${ctx.getString(id)}」应出现", nodes.isNotEmpty())
        }
    }

    @Test
    fun organizeCardsStayHiddenForNonAdmin() {
        compose.setContentThemed {
            StorageScreen(
                page = page(),
                canOrganize = false,
                scanning = false,
                onOpenTrash = {},
                onShowFile = {},
                onScanDup = {},
                onShowDupGroups = {},
            )
        }
        compose.onAllNodesWithText(ctx.getString(R.string.storage_section_organize)).assertCountEquals(0)
    }
}
