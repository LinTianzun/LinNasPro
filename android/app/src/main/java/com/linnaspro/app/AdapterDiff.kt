package com.linnaspro.app

import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

/**
 * 局部绑定负载(AND-P-01)。
 *
 * 只刷新勾选态 / 背景 / 播放进度标签这类「视觉状态」,不重新执行 `Coil.load()`,
 * 避免一次选中变化就把整屏缩略图重新请求一遍。
 */
const val PAYLOAD_VISUALS = "linnas.visuals"

/**
 * 把「整表替换」折算成 [DiffUtil] 增量更新后再派发。
 *
 * 改造前四处适配器都用 `notifyDataSetChanged()`,任何一次刷新(静默同步、勾选变化、
 * 排序切换)都会把所有可见行重新绑定,连带触发 Coil 重新加载缩略图,低端机上是
 * 掉帧和图片闪烁的主要来源。
 *
 * [swap] 在派发之前把适配器内部列表换成 new,保证 position 与新列表一致。
 */
internal fun <T> RecyclerView.Adapter<*>.dispatchDiff(
    old: List<T>,
    new: List<T>,
    areItemsTheSame: (T, T) -> Boolean,
    areContentsTheSame: (T, T) -> Boolean,
    swap: (List<T>) -> Unit,
) {
    val diff = DiffUtil.calculateDiff(
        object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = old.size
            override fun getNewListSize(): Int = new.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                areItemsTheSame(old[oldItemPosition], new[newItemPosition])
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                areContentsTheSame(old[oldItemPosition], new[newItemPosition])
        },
        true,
    )
    swap(new)
    diff.dispatchUpdatesTo(this)
}

// ---------- 文件页行(ListRow)的 Diff 语义 ----------

/**
 * 行的身份键。库行按库 id、文件行按完整虚拟路径(目录列表里 vpath 为空时退化为名字,
 * 同一目录内名字唯一)。
 *
 * 注意:媒体库隐藏徽标(AND-P-01 里折进 [ListRow.FileRow.hidden])不参与身份,
 * 否则切换隐藏状态会变成「删除 + 插入」的错位动画。
 */
internal fun listRowKey(row: ListRow): String = when (row) {
    is ListRow.Lib -> "lib:" + row.lib.id
    is ListRow.FileRow -> "file:" + (row.e.vpath ?: row.e.name)
}

/** 内容是否一致:identity 之外还包括隐藏徽标与条目本身字段。 */
internal fun listRowSameContent(a: ListRow, b: ListRow): Boolean = a == b
/**
 * 把「是否已从媒体库隐藏」折进 [ListRow.FileRow],让它参与 DiffUtil 的内容比较。
 *
 * 媒体库配置变化后列表会重新提交,但条目字段一模一样;不折进内容比较的话
 * DiffUtil 判定「没变化」,徽标就会停在旧状态。状态一致时返回原列表(不做多余分配)。
 */
internal fun decorateListRows(
    rows: List<ListRow>,
    checker: ((Entry) -> Boolean)?,
): List<ListRow> {
    if (checker == null) return rows
    var changed = false
    val out = rows.map { row ->
        if (row is ListRow.FileRow) {
            val hidden = checker(row.e)
            if (hidden != row.hidden) {
                changed = true
                row.copy(hidden = hidden)
            } else {
                row
            }
        } else {
            row
        }
    }
    return if (changed) out else rows
}
