package com.linnaspro.app.ui.inbox

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 收集箱纯逻辑:体积格式化、扩展名解析、有效期、表单校验、全选可见行。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
class InboxLogicTest {

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun sizeText_units() {
        assertEquals("512 B", inboxSizeText(512))
        assertEquals("1 KB", inboxSizeText(1024))
        assertEquals("1.5 KB", inboxSizeText(1536))
        assertEquals("2 KB", inboxSizeText(2048))
        assertEquals("1 MB", inboxSizeText(1024L * 1024L))
        assertEquals("5 MB", inboxSizeText(5L * 1024L * 1024L))
        assertEquals("1 GB", inboxSizeText(1024L * 1024L * 1024L))
    }

    @Test
    fun parseExts_trimsDedupesAndLowercases() {
        assertEquals(listOf("jpg", "png"), inboxParseExts("JPG, .PNG; jpg ,, "))
        assertEquals(emptyList<String>(), inboxParseExts("   "))
        assertEquals(listOf("mp4"), inboxParseExts(".mp4"))
    }

    @Test
    fun validateCreate_ranges() {
        assertEquals(InboxCreateError.Expires, inboxValidateCreate(0, 50, 512))
        assertEquals(InboxCreateError.Expires, inboxValidateCreate(8761, 50, 512))
        assertEquals(InboxCreateError.Expires, inboxValidateCreate(null, 50, 512))
        assertEquals(InboxCreateError.MaxFiles, inboxValidateCreate(72, 0, 512))
        assertEquals(InboxCreateError.MaxFiles, inboxValidateCreate(72, 201, 512))
        assertEquals(InboxCreateError.MaxFileMb, inboxValidateCreate(72, 50, 0))
        assertEquals(InboxCreateError.MaxFileMb, inboxValidateCreate(72, 50, 10241))
        assertEquals(InboxCreateError.None, inboxValidateCreate(72, 50, 512))
        assertEquals(InboxCreateError.None, inboxValidateCreate(1, 1, 1))
        assertEquals(InboxCreateError.None, inboxValidateCreate(8760, 200, 10240))
    }

    @Test
    fun toggleAllVisible_onlyTouchesVisibleRows() {
        assertEquals(setOf("a", "b"), inboxToggleAllVisible(listOf("a", "b"), emptySet()))
        // 可见行已全选 -> 从选中集移除可见行,保留不可见的 c
        assertEquals(setOf("c"), inboxToggleAllVisible(listOf("a", "b"), setOf("a", "b", "c")))
        // 仅选中了部分可见行 -> 补齐全选,不动不可见的 c
        assertEquals(setOf("a", "b", "c"), inboxToggleAllVisible(listOf("a", "b"), setOf("a", "c")))
        // 空可见集不改动
        assertEquals(setOf("z"), inboxToggleAllVisible(emptyList(), setOf("z")))
    }

    @Test
    fun expiry_structured() {
        val now = 1_000_000L
        assertEquals(
            InboxExpiry(forever = false, expired = false, days = 2, hours = 3, minutes = 30),
            inboxExpiry(now + 2 * 86400 + 3 * 3600 + 30 * 60, now),
        )
        assertTrue(inboxExpiry(0L, now).forever)
        assertTrue(inboxExpiry(now - 10, now).expired)
        assertFalse(inboxExpiry(now + 60, now).expired)
    }

    @Test
    fun expiryText_localized() {
        val now = 2_000_000L
        assertEquals("剩 1 天 1 小时", inboxExpiryText(now + 25 * 3600, now, resources))
        assertEquals("剩 2 小时 5 分", inboxExpiryText(now + 2 * 3600 + 5 * 60, now, resources))
        assertEquals("剩 1 分", inboxExpiryText(now + 30, now, resources))
        assertEquals("永久有效", inboxExpiryText(0L, now, resources))
        assertEquals("已过期", inboxExpiryText(now - 1, now, resources))
    }
}
