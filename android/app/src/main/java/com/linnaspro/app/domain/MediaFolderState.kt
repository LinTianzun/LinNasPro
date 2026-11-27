package com.linnaspro.app.domain

import com.linnaspro.app.Entry

/**
 * 媒体库「文件夹模式」纯状态 —— Phase A2b 从 MainActivity 的
 * renderMediaFolder / mediaFolderFiles / onMediaOpenFolder / mediaFolderBack 抽取。
 *
 * 服务端 /api/media 只返回文件,目录树由 vpath 推导:
 * 当前目录的下一层目录 = vpath 命中当前前缀、且再无更深一层的那些目录。
 * 此类不依赖 Android,可在纯 JVM 单测中验证。
 */
class MediaFolderState(initialPath: String = "") {

    /** 当前目录(空串 = 根);目录之间以 "/" 分隔,如 /lib1/电影。 */
    var path: String = initialPath
        private set

    private val backStack = ArrayDeque<String>()

    /** 全量媒体条目(当前类型;loadMedia 分页拉满后写入)。 */
    var entries: List<Entry> = emptyList()
        private set

    /** 装入当前类型下的全部媒体条目(每次 loadMedia 完成时调用)。 */
    fun setEntries(all: List<Entry>) {
        entries = all
    }

    /** 回到根并清空返回栈(切换类型 / 切回平铺模式时调用)。 */
    fun resetPath() {
        path = ""
        backStack.clear()
    }

    /** 进入某目录(vpath);返回是否真的发生了变化。 */
    fun enter(vp: String): Boolean {
        if (vp == path) return false
        backStack.addLast(path)
        path = vp
        return true
    }

    /**
     * 返回上一级;返回「是否发生了跳转」。
     * 注意与旧实现语义一致:调用方(MainActivity.mediaFolderBack)在文件夹模式下
     * 无论是否可后退都返回 true 以吞掉返回键。
     */
    fun back(): Boolean {
        if (backStack.isEmpty()) return false
        path = backStack.removeLast()
        return true
    }

    /** 当前目录下一层:目录(由 vpath 推导,排前)+ 直属文件,与旧实现口径一致。 */
    fun listCurrent(): MediaFolderPage {
        val prefix = if (path.isEmpty()) "/" else "$path/"
        val dirs = LinkedHashSet<String>()
        val files = mutableListOf<Entry>()
        for (e in entries) {
            val vp = e.vpath ?: continue
            if (!vp.startsWith(prefix)) continue
            val rest = vp.substring(prefix.length)
            val slash = rest.indexOf('/')
            if (slash < 0) {
                files += e
            } else {
                dirs += prefix + rest.substring(0, slash)
            }
        }
        return MediaFolderPage(
            dirs = dirs.map { Entry(it.substringAfterLast('/'), true, 0L, 0L, it) },
            files = files,
        )
    }

    /** 当前目录的直属文件(播放列表口径,与 listCurrent().files 相同)。 */
    fun currentFiles(): List<Entry> = listCurrent().files
}

/** 一次目录渲染所需的数据:推导出的子目录(排前)+ 直属文件。 */
data class MediaFolderPage(val dirs: List<Entry>, val files: List<Entry>) {
    val isEmpty: Boolean get() = dirs.isEmpty() && files.isEmpty()
}
