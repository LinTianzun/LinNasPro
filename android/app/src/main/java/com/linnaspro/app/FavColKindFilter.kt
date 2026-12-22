package com.linnaspro.app

/**
 * 我的收藏 / 我的合集 的类型筛选(对齐 Web 端 aggRows.ts 的 AggFilterKind 口径):
 *  - 收藏页:收藏夹(分组容器)只在「全部 / 文件夹」下显示;散落收藏按自身文件类型命中;
 *  - 合集页:合集是容器,类型键按「合集里含有该类条目」解释(文件夹 → 含文件夹;视频 → 含视频……)。
 * 纯函数,不依赖 Android,便于单测。
 */
object FavColKinds {
    data class Def(val key: String, @androidx.annotation.StringRes val labelRes: Int)

    /** 筛选胶囊顺序,与 Web FileToolbar / AggFilterBar 同一套类型键。 */
    val DEFS = listOf(
        Def("", R.string.favcol_kind_all),
        Def("folder", R.string.favcol_kind_folder),
        Def("video", R.string.favcol_kind_video),
        Def("image", R.string.favcol_kind_image),
        Def("audio", R.string.favcol_kind_audio),
        Def("doc", R.string.favcol_kind_doc),
        Def("archive", R.string.favcol_kind_archive),
        Def("other", R.string.favcol_kind_other),
    )

    /** 按目录位 + 文件名推断类型键,扩展名分类一律走 [FileKinds] 权威口径。 */
    fun kindOf(name: String, isDir: Boolean): String {
        if (isDir) return "folder"
        val ext = FileKinds.extOf(name)
        return when {
            ext in FileKinds.VIDEO -> "video"
            ext in FileKinds.IMAGE -> "image"
            ext in FileKinds.AUDIO -> "audio"
            ext in FileKinds.DOCUMENT -> "doc"
            ext in FileKinds.ARCHIVE -> "archive"
            else -> "other"
        }
    }

    /** 单条收藏是否命中类型筛选(kind 为空 = 全部)。 */
    fun matchFavorite(vpath: String, name: String, isDir: Boolean, kind: String): Boolean {
        if (kind.isEmpty()) return true
        return kindOf(name.ifBlank { vpath }, isDir) == kind
    }

    /** 收藏夹(分组容器)只在「全部 / 文件夹」视角下展示,与 Web 端把收藏夹视为 isDir 行一致。 */
    fun matchFavoriteFolder(kind: String): Boolean = kind.isEmpty() || kind == "folder"

    /** 合集是否含有 [kind] 类型条目(目录条目只命中「文件夹」,文件条目按扩展名分类)。 */
    fun matchCollection(entries: List<CollectionEntry>, kind: String): Boolean {
        if (kind.isEmpty()) return true
        return entries.any { en ->
            if (kind == "folder") en.isDir else !en.isDir && kindOf(en.name.ifBlank { en.vpath }, false) == kind
        }
    }

    /** 对合集列表做类型筛选(不改入参)。 */
    fun filterCollections(cols: List<Collection>, kind: String): List<Collection> =
        if (kind.isEmpty()) cols else cols.filter { matchCollection(it.entries, kind) }
}