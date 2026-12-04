package com.linnaspro.app.ui.share

import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.share.ShareIntake

/**
 * 分享接收页「保存位置」的纯规则(无 Android 依赖,可直接 JVM 单测)。
 *
 * 虚拟路径规则沿用全仓约定:`/libId/子目录/...`;库根是 `/libId`。
 * 这里只负责字符串与列表变换,IO(拉库列表 / 列目录 / 校验目录)留在
 * [com.linnaspro.app.ShareReceiverActivity],便于失败重试与回落。
 */
object ShareTargetLogic {

    /** 本地记住「用户上次选择的保存目录」的偏好键(值为完整虚拟路径)。 */
    const val PREF_KEY_SHARE_TARGET_DIR = "share_target_dir"

    /** 解析出的目标目录 + 当次库列表(展示时要用库名把 `/libId` 翻成人类可读)。 */
    data class ResolvedTarget(val dir: String, val libs: List<Library>)

    /**
     * 规范化为 `""`(库列表层)或 `/a/b`(绝对虚拟路径)。
     *
     * 去掉首尾与重复分隔符;`/` 与空串都表示「还没进库」。
     */
    fun normalizeVpath(path: String): String {
        val segments = path.trim().trim('/').split('/').filter { it.isNotBlank() }
        return if (segments.isEmpty()) "" else "/" + segments.joinToString("/")
    }

    /** 父路径拼接:父路径为空时子名就是顶层路径。 */
    fun joinVpath(parent: String, name: String): String {
        val base = normalizeVpath(parent)
        val child = name.trim().trim('/')
        if (child.isEmpty()) return base
        return if (base.isEmpty()) "/$child" else "$base/$child"
    }

    /**
     * 上一级路径:库根(`/libId`)与空路径都返回 `""`,表示回到库列表。
     */
    fun parentVpath(path: String): String {
        val normalized = normalizeVpath(path)
        if (normalized.count { it == '/' } <= 1) return ""
        return normalized.substringBeforeLast('/')
    }

    /** 库根虚拟路径。 */
    fun libraryPath(lib: Library): String = normalizeVpath("/" + lib.id)

    /** 可写库:`enabled` 且非只读,顺序保持服务端返回顺序。 */
    fun writableLibs(libs: List<Library>): List<Library> = libs.filter { it.enabled && !it.readOnly }

    /** 目录列表里只有目录可选,文件不进入选择器。 */
    fun isSelectableFolder(entry: Entry): Boolean = entry.isDir

    /** 只保留目录并按名称不区分大小写升序;同名保持原顺序。 */
    fun sortedFolders(entries: List<Entry>): List<Entry> =
        entries.filter { isSelectableFolder(it) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /**
     * 人类可读目录文案:`库名/子路径`;库根只显示库名;未知库退化为原始段。
     */
    fun dirDisplay(vpath: String, libs: List<Library>): String {
        val path = normalizeVpath(vpath)
        if (path.isEmpty()) return ""
        val segments = path.trimStart('/').split('/')
        val lib = libs.firstOrNull { it.id == segments.first() }
        val rest = segments.drop(1)
        return when {
            lib == null -> segments.joinToString("/")
            rest.isEmpty() -> lib.name
            else -> lib.name + "/" + rest.joinToString("/")
        }
    }

    /** 目标是否落在某个可写库内(仅路径判断,不校验服务端是否存在)。 */
    fun isWritableTarget(vpath: String, libs: List<Library>): Boolean {
        val path = normalizeVpath(vpath)
        if (path.isEmpty()) return false
        val libId = path.trimStart('/').substringBefore('/')
        return writableLibs(libs).any { it.id == libId }
    }

    /**
     * 进入页面时的目标目录:记住的目录仍可用就直接用,否则回落自动选择。
     *
     * 「可用」由调用方先做校验(库仍可写且 `ls` 成功),这里只做纯选择。
     */
    fun chooseInitialDir(remembered: String, rememberedUsable: Boolean, fallback: String): String {
        val rememberedPath = normalizeVpath(remembered)
        if (rememberedPath.isNotEmpty() && rememberedUsable) return rememberedPath
        return normalizeVpath(fallback)
    }

    /** 自动选择回落规则:最近上传目录优先,其次第一个可写库根;都没有返回空串。 */
    fun fallbackDir(recents: List<String>, libs: List<Library>): String {
        val recentPaths = recents.map { normalizeVpath(it) }.filter { it.isNotEmpty() }
        return normalizeVpath(ShareIntake.defaultUploadDir(recentPaths, writableLibs(libs).map { it.id }))
    }

    /** 库里任意层级都可以作为保存位置(含库根)。 */
    fun canUseDir(vpath: String): Boolean = normalizeVpath(vpath).isNotEmpty()
}
