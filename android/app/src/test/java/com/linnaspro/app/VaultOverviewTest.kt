package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保险箱根层「存储库总览」的纯逻辑测试(不依赖 Compose / 网络)。
 *
 * 覆盖:VaultRoot 主根识别与进入路径、已用占比、可见卡片过滤,
 * 以及容量格式化(顺带锁死 1024 进制 + 单位换算,防止 1000/1024 混用回归)。
 */
class VaultOverviewTest {

    @Test
    fun mainRootIsDetectedByIdBlank() {
        assertTrue(VaultRoot().isMain)
        assertTrue(VaultRoot(id = "", libId = "").isMain)
        assertFalse(VaultRoot(id = "3", libId = "3").isMain)
    }

    @Test
    fun entryPathUsesLibAnchorAndEmptyForMain() {
        assertEquals("", VaultRoot().entryPath)
        assertEquals("", VaultRoot(id = "", libId = "").entryPath)
        assertEquals("lib:3", VaultRoot(id = "3", libId = "3").entryPath)
        assertEquals("lib:abc", VaultRoot(id = "x", libId = "abc").entryPath)
        // 回归(第110轮「默认保险箱读取失败/路径无效」):主根物理上落在某个存储库内时,
        // 服务端会把该库 id 塞进 libId(libName 同库名),但主根的入口语义仍是「汇总根层」= 空串。
        // 若按 libId 拼成 lib:<id>,进入的其实是那个库而不是主根;那个库保险箱目录未建立时
        // 服务端 errBadPath → 400「路径无效」或读取失败,正是用户看到的现象。
        assertEquals("", VaultRoot(id = "", name = "保险箱", libId = "lib1", libName = "文档库").entryPath)
        assertEquals("", VaultRoot(id = "", libId = "1", libName = "本地").entryPath)
    }

    @Test
    fun mainRootStaysMainEvenWhenLibIdPresent() {
        // id 为空(主根)时,即使带着 libId 也仍是主根,入口必须为空串。
        val r = VaultRoot(id = "", name = "保险箱", libId = "lib1", libName = "文档库", files = 5, usedBytes = 1024)
        assertTrue(r.isMain)
        assertEquals("", r.entryPath)
    }

    @Test
    fun usedFractionIsClamped() {
        assertEquals(0f, VaultRoot(usedBytes = 10, totalBytes = 0).usedFraction(), 0.0001f)
        assertEquals(0.5f, VaultRoot(usedBytes = 50, totalBytes = 100).usedFraction(), 0.0001f)
        // 已用 > 总量(服务端口径偏差)时不允许进度条越界。
        assertEquals(1f, VaultRoot(usedBytes = 200, totalBytes = 100).usedFraction(), 0.0001f)
        // 负数按 0。
        assertEquals(0f, VaultRoot(usedBytes = -5, totalBytes = 100).usedFraction(), 0.0001f)
    }

    @Test
    fun emptyMainRootIsHiddenButNonEmptyShown() {
        val emptyMain = VaultRoot(id = "", name = "保险箱")
        val lib = VaultRoot(id = "3", name = "本地", libId = "3", libName = "本地", files = 2)
        // 空的默认根不显示,存储库根始终显示。
        assertEquals(listOf(lib), visibleVaultRoots(listOf(emptyMain, lib)))
        // 默认根里有内容则显示。
        val usedMain = VaultRoot(id = "", name = "保险箱", usedBytes = 1024, files = 1)
        assertEquals(listOf(usedMain, lib), visibleVaultRoots(listOf(usedMain, lib)))
        // 只有件数、没有字节也算有内容。
        val filesOnlyMain = VaultRoot(id = "", files = 3)
        assertEquals(listOf(filesOnlyMain), visibleVaultRoots(listOf(filesOnlyMain)))
    }

    @Test
    fun capacityFormattingUses1024AndHasTb() {
        // 1024 进制:1 KB / 1 MB / 1 GB / 1 TB 各跳一档。
        assertEquals("0 B", FileFormat.size(0))
        assertEquals("512 B", FileFormat.size(512))
        assertEquals("1.0 KB", FileFormat.size(1024))
        assertEquals("1.0 MB", FileFormat.size(1024L * 1024))
        assertEquals("1.0 GB", FileFormat.size(1024L * 1024 * 1024))
        assertEquals("1.0 TB", FileFormat.size(1024L * 1024 * 1024 * 1024))
        // 若误用 1000 进制,1000 会显示成 1000 B 而非 0.98 KB 级别;此处锁死边界在 1024。
        assertEquals("1023 B", FileFormat.size(1023))
    }
}
