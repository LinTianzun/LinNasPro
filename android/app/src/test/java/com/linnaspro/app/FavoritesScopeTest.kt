package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** 收藏/最近访问必须按普通界面与保险箱分库,两边键不能相同。 */
class FavoritesScopeTest {
    @Test
    fun normalAndVaultUseSeparateKeys() {
        val normal = FavoritesStore.scopeKeys(vault = false)
        val vault = FavoritesStore.scopeKeys(vault = true)

        assertNotEquals("收藏键不能共用", normal.first, vault.first)
        assertNotEquals("最近访问键不能共用", normal.second, vault.second)
        assertEquals("favorites", normal.first)
        assertEquals("recent", normal.second)
        assertEquals("favorites_vault", vault.first)
        assertEquals("recent_vault", vault.second)
    }
}
