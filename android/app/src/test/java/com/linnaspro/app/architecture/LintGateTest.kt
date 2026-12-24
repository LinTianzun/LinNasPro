package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A3：lint 门禁必须是真的门，不是只出报告。
 *
 * 这里不跑 Android Lint（JVM 单测里跑不起来），而是守住三件事，
 * 任何一件被改回去都会让"新增一条 Error 也不红"：
 *  1. `app/build.gradle.kts` 的 lint 块必须 `abortOnError = true`（否则 Error 只打印不失败）；
 *  2. CI 必须真的调 `:app:lintDebug`（否则门禁再严也没人推开）；
 *  3. `lint-baseline.xml` 的问题数只能减少不能增加——基线一旦被人用
 *     `lint --update-baseline` 无脑刷大，历史告警就被"合法化"了。
 */
class LintGateTest {

    private val app: File = File("src/main/../../").canonicalFile
    private val moduleDir: File = File(".").canonicalFile

    private fun locate(relative: String): File {
        val candidates = listOf(File(moduleDir, relative), File(moduleDir.parentFile, relative))
        return candidates.firstOrNull { it.exists() }
            ?: error("找不到文件：$relative（工作目录 ${moduleDir.path}）")
    }

    @Test
    fun abortOnErrorIsEnabled() {
        val gradle = locate("build.gradle.kts").readText()
        val block = Regex("""lint\s*\{([\s\S]*?)\n\s{0,8}\}""").find(gradle)?.groupValues?.get(1)
            ?: error("build.gradle.kts 里找不到 lint { } 配置块")
        assertTrue(
            "lint 块必须 abortOnError = true，否则新增 Error 只会出报告不会让构建变红：$block",
            block.contains("abortOnError = true"),
        )
        assertTrue(
            "lint 块必须引用 lint-baseline.xml 作为棘轮基线：$block",
            block.contains("lint-baseline.xml"),
        )
    }

    @Test
    fun ciActuallyRunsLint() {
        val repo = moduleDir.parentFile.parentFile
        val workflow = File(repo, ".github/workflows/android-ci.yml")
        assertTrue("CI 工作流缺失：${workflow.path}", workflow.exists())
        val text = workflow.readText()
        assertTrue(
            "android-ci.yml 必须调用 :app:lintDebug，否则 lint 门禁不会被触发",
            text.contains(":app:lintDebug"),
        )
    }

    @Test
    fun baselineOnlyShrinks() {
        val baseline = locate("lint-baseline.xml")
        assertTrue("lint 基线缺失：${baseline.path}", baseline.exists())
        val issues = Regex("<issue\\b").findAll(baseline.readText()).count()
        assertTrue(
            "lint-baseline.xml 现有 $issues 条，超过上限 $BASELINE_CEILING。" +
                "修掉告警时请把上限一起下调；千万不要用 --update-baseline 把新问题写进基线。",
            issues <= BASELINE_CEILING,
        )
    }

    private companion object {
        /** 2.4.150 清理未用资源 + PluralsCandidate + 部分 AutoboxingStateCreation 后的实测基线（414）。只允许往下改。 */
        const val BASELINE_CEILING = 414
    }
}
