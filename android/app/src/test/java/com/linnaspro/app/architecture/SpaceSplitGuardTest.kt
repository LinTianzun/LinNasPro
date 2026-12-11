package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 空间页拆分护栏（2.4.51）：`SpaceActivity.kt` 原来 1606 行，拆成主文件 + 四个扩展文件后，
 * 1. 主文件不得再胀回去（上限 700 行）；
 * 2. 拆出去的关键函数必须还在对应文件（防止复制回主文件或另起一份实现）；
 * 3. 主文件不得再定义这些函数。
 */
class SpaceSplitGuardTest {

    private val dir = File("src/main/java/com/linnaspro/app")

    private fun read(name: String): String {
        val f = File(dir, name)
        assertTrue("找不到 $name", f.isFile)
        return f.readText()
    }

    @Test
    fun 主文件不得超过上限() {
        val n = read("SpaceActivity.kt").lines().count { it.isNotBlank() }
        assertTrue("SpaceActivity.kt 又长到 $n 行了（上限 700），请继续按职责拆分", n <= 700)
    }

    @Test
    fun 拆出去的函数必须仍在对应文件() {
        val expect = mapOf(
            "SpaceMessageList.kt" to listOf(
                "fun SpaceActivity.render(",
                "fun SpaceActivity.messageRow(",
                "fun SpaceActivity.pendingRow(",
                "fun SpaceActivity.attachmentView(",
                "fun SpaceActivity.bubbleBackground(",
            ),
            "SpaceComposeSend.kt" to listOf(
                "fun SpaceActivity.sendText(",
                "fun SpaceActivity.uploadOne(",
                "fun SpaceActivity.retryPending(",
                "fun SpaceActivity.startSse(",
                "fun SpaceActivity.pull(",
            ),
            "SpaceSelectSearch.kt" to listOf(
                "fun SpaceActivity.enterSelect(",
                "fun SpaceActivity.openSearch(",
                "fun SpaceActivity.showMessageActions(",
                "fun SpaceActivity.confirmDelete(",
            ),
            "SpaceAttachmentOps.kt" to listOf(
                "fun SpaceActivity.playAttachment(",
                "fun SpaceActivity.showAttachmentActions(",
                "fun SpaceActivity.pickLibrary(",
                "fun SpaceActivity.showManage(",
            ),
        )
        for ((file, keys) in expect) {
            val src = read(file)
            for (k in keys) assertTrue("$file 缺少 $k", src.contains(k))
        }
    }

    @Test
    fun 主文件不得重复定义已拆出的函数() {
        val main = read("SpaceActivity.kt")
        val moved = listOf(
            "fun SpaceActivity.render(",
            "fun SpaceActivity.sendText(",
            "fun SpaceActivity.openSearch(",
            "fun SpaceActivity.playAttachment(",
        )
        val offenders = moved.filter { main.contains(it) }
        assertTrue("主文件又定义了已拆出的函数: $offenders", offenders.isEmpty())
    }
}
