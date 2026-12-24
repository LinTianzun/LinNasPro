package com.linnaspro.app

import com.linnaspro.app.ui.vault.VaultItem
import com.linnaspro.app.ui.vault.VaultSortKey
import com.linnaspro.app.ui.vault.VaultSortState
import com.linnaspro.app.ui.vault.applyVaultListTools
import com.linnaspro.app.ui.vault.defaultVaultSortDesc
import com.linnaspro.app.ui.vault.naturalNameCompare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultListToolsTest {
    private val up = VaultItem(rel = "..", name = ".. 返回上级", meta = "", isDir = true, up = true)
    private val dirA = VaultItem("a/", "a", "", true, size = 0, modTime = 300)
    private val dirZ = VaultItem("z/", "z", "", true, size = 0, modTime = 50)
    private val ep2 = VaultItem("第2集.mp4", "第2集.mp4", "", false, size = 20, modTime = 100)
    private val ep10 = VaultItem("第10集.mp4", "第10集.mp4", "", false, size = 10, modTime = 200)
    private val items = listOf(up, ep10, dirZ, ep2, dirA)

    @Test fun naturalCompareSortsNumbersByValue() {
        assertTrue(naturalNameCompare("第2集", "第10集") < 0)
        assertTrue(naturalNameCompare("A.mp4", "a.mp4") == 0)
    }

    @Test fun upStaysFirstAndDirsStayBeforeFiles() {
        val out = applyVaultListTools(items, "", VaultSortState(VaultSortKey.NAME, false))
        assertEquals(listOf("..", "a/", "z/", "第2集.mp4", "第10集.mp4"), out.map { it.rel })
    }

    @Test fun sortByTimeAndSizeRespectsDirection() {
        val byTimeDesc = applyVaultListTools(items, "", VaultSortState(VaultSortKey.TIME, true))
        assertEquals(listOf("..", "a/", "z/", "第10集.mp4", "第2集.mp4"), byTimeDesc.map { it.rel })
        val bySizeDesc = applyVaultListTools(items, "", VaultSortState(VaultSortKey.SIZE, true))
        assertEquals(listOf("..", "a/", "z/", "第2集.mp4", "第10集.mp4"), bySizeDesc.map { it.rel })
    }

    @Test fun searchFiltersByNameOrLibraryAndKeepsUp() {
        val out = applyVaultListTools(items, "第2集", VaultSortState())
        assertEquals(listOf("..", "第2集.mp4"), out.map { it.rel })
        val lib = listOf(VaultItem("f", "x.bin", "", false, libName = "家庭影音"))
        assertEquals(listOf("f"), applyVaultListTools(lib, "影音", VaultSortState()).map { it.rel })
    }

    @Test fun defaultDirectionMatchesFields() {
        assertFalse(defaultVaultSortDesc(VaultSortKey.NAME))
        assertTrue(defaultVaultSortDesc(VaultSortKey.TIME))
        assertTrue(defaultVaultSortDesc(VaultSortKey.SIZE))
    }
}