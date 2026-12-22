package com.linnaspro.app

import com.linnaspro.app.ui.share.ShareRowView
import com.linnaspro.app.ui.share.shareMatchesFilter
import com.linnaspro.app.ui.share.visibleShares
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 分享状态筛选(对齐服务端 /api/shares?state= 与 Web FileToolbar 的 SHARE_STATES 口径)。 */
class SharesFilterTest {

    private fun row(
        id: String,
        expired: Boolean = false,
        disabled: Boolean = false,
        hasPassword: Boolean = false,
        oneTime: Boolean = false,
    ) = ShareRowView(
        id = id, title = id, subtitle = "", trailing = "",
        expired = expired, disabled = disabled, hasPassword = hasPassword, oneTime = oneTime,
    )

    private val all = listOf(
        row("active"),
        row("expired", expired = true),
        row("disabled", disabled = true),
        row("pwd", hasPassword = true),
        row("once", oneTime = true),
        row("expiredPwd", expired = true, hasPassword = true),
    )

    @Test fun allFilterKeepsEverything() {
        assertEquals(6, visibleShares(all, "").size)
    }

    @Test fun activeExcludesExpiredAndDisabled() {
        val ids = visibleShares(all, "active").map { it.id }.toSet()
        assertEquals(setOf("active", "pwd", "once"), ids)
    }

    @Test fun expiredAndDisabledAreDisjoint() {
        // 同时过期又停用的行,两个筛选都命中;但单独过期/单独停用各自只进一个桶
        assertTrue(shareMatchesFilter(row("x", expired = true, disabled = true), "expired"))
        assertTrue(shareMatchesFilter(row("x", expired = true, disabled = true), "disabled"))
        assertFalse(shareMatchesFilter(row("x", expired = true, disabled = true), "active"))
        assertEquals(setOf("expired", "expiredPwd"), visibleShares(all, "expired").map { it.id }.toSet())
        assertEquals(setOf("disabled"), visibleShares(all, "disabled").map { it.id }.toSet())
    }

    @Test fun passwordAndOneTimeFlags() {
        assertEquals(setOf("pwd", "expiredPwd"), visibleShares(all, "password").map { it.id }.toSet())
        assertEquals(setOf("once"), visibleShares(all, "onetime").map { it.id }.toSet())
    }

    @Test fun unknownFilterFallsBackToAll() {
        assertEquals(6, visibleShares(all, "nonsense").size)
    }
}