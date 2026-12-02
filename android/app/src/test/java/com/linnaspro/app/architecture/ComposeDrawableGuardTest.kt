package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 静态守卫:Compose 的 `painterResource` 只接受**矢量**(`<vector>`)或位图(webp/png/jpg),
 * 一旦有人把 `<shape>` / `<layer-list>` / `<selector>` 这类 XML 画给它,运行时会抛
 * `IllegalArgumentException: Only VectorDrawables and rasterized asset types are supported`。
 *
 * v1.8.80 就因此在「进入空目录」时崩溃(空状态插图 bg_empty 是 layer-list),所以加这条守卫,
 * 在编译期外的单测阶段就拦住同类写法。
 */
class ComposeDrawableGuardTest {

    private val mainDir: File by lazy {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            val candidate = File(dir, "app/src/main")
            if (candidate.isDirectory) return@lazy candidate
            val androidCandidate = File(dir, "android/app/src/main")
            if (androidCandidate.isDirectory) return@lazy androidCandidate
            dir = dir.parentFile
        }
        File(".") // 源码不可见时退化为空扫描(仓库外运行)
    }

    private val painterCall = Regex("""painterResource\(\s*(?:if\s*\([^)]*\)\s*)R\.drawable\.(\w+)""")
    private val secondBranch = Regex("""else\s+R\.drawable\.(\w+)""")

    @Test
    fun painterResourceOnlyUsesVectorOrRasterDrawables() {
        val kotlinFiles = mainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        if (kotlinFiles.isEmpty()) {
            assertTrue("源码目录不可见,跳过:${mainDir.absolutePath}", true)
            return
        }
        val offenders = linkedSetOf<String>()
        val missing = linkedSetOf<String>()
        for (file in kotlinFiles) {
            val text = file.readText()
            if (!text.contains("painterResource(")) continue
            val names = painterCall.findAll(text).map { it.groupValues[1] }.toMutableList()
            names += secondBranch.findAll(text).map { it.groupValues[1] }
            for (name in names) {
                val drawable = findDrawable(name)
                when {
                    drawable == null -> missing += name
                    drawable.extension == "xml" && !isVector(drawable.readText()) ->
                        offenders += "$name (${file.name}: ${drawable.name})"
                }
            }
        }
        assertTrue(
            "painterResource 只支持 vector/位图,以下资源是 shape/layer-list/selector:\n" +
                offenders.joinToString("\n") + (if (missing.isEmpty()) "" else "\n未找到资源: $missing"),
            offenders.isEmpty() && missing.isEmpty(),
        )
    }

    /** 判定是否矢量图:跳过 BOM / XML 声明 / 注释后看首个元素是不是 <vector>。 */
    private fun isVector(text: String): Boolean {
        var t = text.removePrefix("\uFEFF").trimStart()
        while (true) {
            t = when {
                t.startsWith("<?xml") -> t.substringAfter("?>", "").trimStart()
                t.startsWith("<!--") -> t.substringAfter("-->", "").trimStart()
                else -> break
            }
        }
        return t.startsWith("<vector")
    }

    private fun findDrawable(name: String): File? {
        val res = File(mainDir, "res")
        return res.listFiles()?.asSequence()
            ?.filter { it.isDirectory && it.name.startsWith("drawable") }
            ?.mapNotNull { dir ->
                dir.listFiles()?.firstOrNull { it.name.substringBeforeLast('.') == name }
            }
            ?.firstOrNull()
    }
}
