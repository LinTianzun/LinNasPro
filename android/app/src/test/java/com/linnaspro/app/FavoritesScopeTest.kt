package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** 收藏/最近访问必须按普通界面与保险箱分库,两边键不能相同。 */
class FavoritesScopeTest {
    @Test
    fun normalAndVaultUseSeparateScopes() {
        val normal = FavoritesStore.scopeOf(vault = false)
        val vault = FavoritesStore.scopeOf(vault = true)

        assertNotEquals("收藏/最近作用域不能共用", normal, vault)
        assertEquals("normal", normal)
        assertEquals("vault", vault)
    }
}
