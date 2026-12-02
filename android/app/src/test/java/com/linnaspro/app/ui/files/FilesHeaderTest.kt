package com.linnaspro.app.ui.files

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Phase B③-5a:文件 Tab 顶部区的排序文案与面包屑回落(i18n-3 起文案走资源)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
class FilesHeaderTest {

    private val resources: Resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `sort label shows key and direction`() {
        assertEquals("名称 ↑", sortLabel(resources, "name", asc = true, filtered = false))
        assertEquals("大小 ↓", sortLabel(resources, "size", asc = false, filtered = false))
        assertEquals("时间 ↑", sortLabel(resources, "mtime", asc = true, filtered = false))
    }

    @Test
    fun `sort label appends filter mark`() {
        assertEquals("名称 ↑ ·筛", sortLabel(resources, "name", asc = true, filtered = true))
        assertEquals("大小 ↓ ·筛", sortLabel(resources, "size", asc = false, filtered = true))
    }

    @Test
    fun `unknown sort key falls back to name`() {
        assertEquals("名称 ↓", sortLabel(resources, "whatever", asc = false, filtered = false))
    }

    @Test
    fun `sort key maps to string resource`() {
        assertEquals(R.string.files_sort_name, sortKeyRes("name"))
        assertEquals(R.string.files_sort_size, sortKeyRes("size"))
        assertEquals(R.string.files_sort_time, sortKeyRes("mtime"))
    }

    @Test
    fun `empty crumbs fall back to root`() {
        assertEquals(listOf("" to ""), crumbPairs(emptyList()))
    }

    @Test
    fun `crumbs are passed through unchanged`() {
        val crumbs = listOf("存储库" to "", "视频库" to "/lib1", "电影" to "/lib1/电影")
        assertEquals(crumbs, crumbPairs(crumbs))
    }
}
