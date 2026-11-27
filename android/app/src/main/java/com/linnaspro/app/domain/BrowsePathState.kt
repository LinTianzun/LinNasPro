package com.linnaspro.app.domain

import com.linnaspro.app.Library

/**
 * 文件 Tab 的路径/面包屑纯状态 —— Phase A2c 从 MainActivity 的
 * curPath / crumbs / showRoot / enterLib / navigateTo / handleBack / vpathOf 抽取。
 *
 * 约定:
 *  - path == "" 表示「存储库根」(展示所有存储库列表)
 *  - crumbs 是 (label, vpath) 对;vpath == "" 的面包屑(「存储库」)点击时回根
 *  - 所有转移规则与旧实现一一对应,可在纯 JVM 单测中验证
 */
class BrowsePathState {

    /** 当前目录;"" = 存储库根。 */
    var path: String = ""
        private set

    private val crumbList = mutableListOf<Pair<String, String>>()

    /** 只读面包屑视图(label, vpath)。 */
    val crumbs: List<Pair<String, String>> get() = crumbList

    /** 是否在存储库根(上传/新建/多选等入口的守卫条件)。 */
    val atRoot: Boolean get() = path.isEmpty()

    /** 回到存储库根(清空面包屑)。 */
    fun showRoot() {
        path = ""
        crumbList.clear()
    }

    /** 进入某个存储库:根面包屑(存储库,"") + 库名。 */
    fun enterLib(lib: Library) {
        path = "/${lib.id}"
        crumbList.clear()
        crumbList.add("存储库" to "")
        crumbList.add(lib.name to path)
    }

    /** 文件列表里点进子目录:面包屑直接追加(旧行为,不去重)。 */
    fun enterChild(name: String, vp: String) {
        crumbList.add(name to vp)
        path = vp
    }

    /** 清空面包屑但保留路径(搜索/收藏里直接跳进深层目录时的旧行为)。 */
    fun clearCrumbs() {
        crumbList.clear()
    }

    /**
     * 跳转到某个 vpath:命中既有面包屑则截断其后(点面包屑回退),
     * 未命中则只改路径(面包屑保持——搜索跳转场景)。返回路径是否变化。
     */
    fun navigateTo(vpath: String): Boolean {
        if (vpath.isEmpty()) {
            val changed = path.isNotEmpty()
            showRoot()
            return changed
        }
        val idx = crumbList.indexOfFirst { it.second == vpath }
        if (idx >= 0) while (crumbList.size > idx + 1) crumbList.removeAt(crumbList.size - 1)
        val changed = path != vpath
        path = vpath
        return changed
    }

    /** 返回键的三种结果(与旧 handleBack 一一对应)。 */
    sealed class BackResult {
        /** 已在根:退出应用(moveTaskToBack)。 */
        object ExitApp : BackResult()

        /** 退到上一级面包屑(带目标 vpath)。 */
        data class GoUp(val vpath: String) : BackResult()

        /** 从应回到根。 */
        object GoRoot : BackResult()
    }

    /** 返回键处理:根 → ExitApp;有面包屑栈 → 上一级;否则 → GoRoot。 */
    fun back(): BackResult = when {
        path.isEmpty() -> BackResult.ExitApp
        crumbList.size > 1 -> BackResult.GoUp(crumbList[crumbList.size - 2].second)
        else -> BackResult.GoRoot
    }

    /** 目录内子条目的 vpath(无绝对 vpath 的目录列表条目用当前路径拼)。 */
    fun childPath(name: String): String =
        if (path.isEmpty()) "" else path.trimEnd('/') + "/" + name

    /**
     * 批量打包下载的 zip 文件名(旧行为):
     * 单选 = 文件名去扩展名;多选 = 当前目录名(空则 "LinNasPro")+"N项"。
     */
    fun zipName(count: Int, singleEntryName: String): String {
        val base = if (count == 1) {
            singleEntryName.substringBeforeLast('.')
        } else {
            path.trimEnd('/').substringAfterLast('/').ifBlank { "LinNasPro" } + "${count}项"
        }
        return "$base.zip"
    }
}
