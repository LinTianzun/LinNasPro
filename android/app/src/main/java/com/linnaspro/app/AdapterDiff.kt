package com.linnaspro.app

import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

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
