package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C1-b:图片查看器必须保持「Compose 承载 chrome + 自绘 pager 页」的结构。
 *
 * 挡三件事：
 * 1. 有人把 XML 顶栏/底栏与 findViewById 那套 View 代码抄回来（主题与大字号适配会再次丢失）；
 * 2. 有人把自绘缩放页从 Compose 树里拆出去（重复两份图片页）；
 * 3. 页面重新膨胀（拆出去的 chrome 要留在 ImageScreen.kt 独立演进）。
 */
class ImageComposeGuardTest {

    private val root: File = File("src/main/java/com/linnaspro/app")

    private fun read(rel: String): String = File(root, rel).readText()

    @Test
    fun activityHasNoXmlChromeLeft() {
        val src = read("ImageActivity.kt")
        assertFalse("不得再引用 activity_image 布局", src.contains("R.layout.activity_image"))
        assertFalse("顶栏/底栏不得再 findViewById 式绑定", src.contains("R.id.topBar"))
        assertFalse("不得再保留 View 版顶栏字段", src.contains("lateinit var topBar"))
        assertTrue("顶栏必须走 Compose", src.contains("ImageTopBar("))
        assertTrue("底栏必须走 Compose", src.contains("ImageBottomPanel("))
        assertTrue("pager 必须由 Compose 挂载", src.contains("ImagePageHost("))
        // 2026-12-11:大图区必须夹在顶栏与底部面板之间(weight),不能再 fillMaxSize 整屏铺开。
        assertTrue(
            "大图区必须用 weight(1f) 占中间,而不是整屏",
            src.contains("ImagePageHost(pager, Modifier.weight(1f).fillMaxWidth())"),
        )
    }

    @Test
    fun layoutFileIsGone() {
        assertFalse(
            "activity_image.xml 已由 Compose 取代，不得复活",
            File("src/main/res/layout/activity_image.xml").exists(),
        )
    }

    @Test
    fun activityStaysUnderLineBudget() {
        val lines = File(root, "ImageActivity.kt").readLines().size
        assertTrue("ImageActivity.kt 现为 $lines 行，超过 880 行上限", lines <= 880)
    }

    @Test
    fun shareActionsExtractedAndNotBackCopied() {
        val src = read("ImageActivity.kt")
        val actions = read("ImageShareActions.kt")
        assertTrue("保存/分享必须走 ImageShareActions", actions.contains("internal fun ImageActivity.saveCurrent()"))
        assertTrue(actions.contains("internal fun ImageActivity.shareCurrent()"))
        assertFalse("saveToTree 不得回抄", src.contains("fun saveToTree"))
        assertFalse("prepareShareUri 不得回抄", src.contains("fun prepareShareUri"))
    }

    @Test
    fun screenKeepsThemeTypeAndNoHardcodedColor() {
        val src = read("ui/image/ImageScreen.kt")
        assertTrue("必须走设计系统字号", src.contains("LinNasType."))
        assertTrue("收藏态必须取主题色", src.contains("LocalLinNasColors"))
        assertFalse("不得写死 ARGB", src.contains("Color(0x"))
        assertTrue("标题必须单行省略", src.contains("maxLines = 1"))
    }
}
