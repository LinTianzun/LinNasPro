package com.linnaspro.app.ui.doc

/** 用户可命名的文档书单(可创建多份,单独加入 / 移出文档)。 */
data class DocBookList(
    val id: String,
    val name: String,
    val createdAt: Long = 0,
    /** 整单最后修改时间(毫秒),跨设备同步按它做整单 LWW;旧数据为 0 时由仓库按创建/条目时间推导。 */
    val updatedAt: Long = 0,
    val items: List<DocSaved> = emptyList(),
)

/** 书单纯逻辑:创建、加入、移出、删除、包含关系与进度同步。 */
object DocBookLists {
    const val MAX_LISTS = 30
    const val MAX_ITEMS = 200
    const val NAME_MAX = 24

    /** 新建书单;名称为空 / 重名(忽略大小写)/ 达到上限时返回 null。 */
    fun create(lists: List<DocBookList>, rawName: String, now: Long): Pair<List<DocBookList>, DocBookList>? {
        val name = rawName.trim().take(NAME_MAX)
        if (name.isEmpty() || lists.size >= MAX_LISTS) return null
        if (lists.any { it.name.trim().equals(name, ignoreCase = true) }) return null
        val list = DocBookList(
            id = "bl_" + now.toString(36) + "_" + (1000..9999).random(),
            name = name,
            createdAt = now,
            updatedAt = now,
            items = emptyList(),
        )
        return (lists + list) to list
    }

    /** 重命名书单;空名 / 与其他书单重名 / 找不到时返回 null。 */
    fun rename(lists: List<DocBookList>, listId: String, rawName: String): List<DocBookList>? {
        val name = rawName.trim().take(NAME_MAX)
        if (name.isEmpty()) return null
        if (lists.none { it.id == listId }) return null
        if (lists.any { it.id != listId && it.name.trim().equals(name, ignoreCase = true) }) return null
        return lists.map { l -> if (l.id == listId) l.copy(name = name) else l }
    }

    /** 已收敛到书单中的文档条目(保留元信息与阅读进度);供新建并加入时使用。 */
    fun entryFor(list: DocBookList, vpath: String): DocSaved? =
        list.items.firstOrNull { it.vpath == vpath }

    /** 加入文档到指定书单(已存在则刷新并置顶,单书单最多 200 条)。 */
    fun add(lists: List<DocBookList>, listId: String, doc: DocSaved): List<DocBookList> =
        lists.map { l ->
            if (l.id != listId) l
            else l.copy(items = (listOf(doc) + l.items.filter { it.vpath != doc.vpath }).take(MAX_ITEMS))
        }

    /** 从指定书单移出文档。 */
    fun remove(lists: List<DocBookList>, listId: String, vpath: String): List<DocBookList> =
        lists.map { l ->
            if (l.id != listId) l else l.copy(items = l.items.filter { it.vpath != vpath })
        }

    /** 删除整份书单(不影响文档本身)。 */
    fun delete(lists: List<DocBookList>, listId: String): List<DocBookList> =
        lists.filter { it.id != listId }

    fun containing(lists: List<DocBookList>, vpath: String): List<DocBookList> =
        lists.filter { l -> l.items.any { it.vpath == vpath } }

    fun contains(list: DocBookList, vpath: String): Boolean =
        list.items.any { it.vpath == vpath }

    /** 阅读进度变化时同步到所有包含该文档的书单条目。 */
    fun syncProgress(lists: List<DocBookList>, vpath: String, page: Int, pct: Int): List<DocBookList> =
        lists.map { l ->
            if (l.items.none { it.vpath == vpath }) l
            else l.copy(items = l.items.map { d ->
                if (d.vpath == vpath) d.copy(page = page, pct = pct) else d
            })
        }
}