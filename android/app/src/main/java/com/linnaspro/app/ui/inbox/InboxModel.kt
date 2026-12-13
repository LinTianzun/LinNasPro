package com.linnaspro.app.ui.inbox

import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.linnaspro.app.InboxItem
import com.linnaspro.app.R

/**
 * 收集箱列表卡片与页面状态。
 *
 * 状态机留在 `InboxActivity`(根包),数据访问也在根包;这里只放界面可直接消费的数据结构,
 * 以及不涉及网络的纯映射 [toInboxCard]。
 */

/** 收集箱列表里一张卡片的展示数据。 */
internal data class InboxCard(
    val id: String,
    val title: String,
    val target: String,
    val expiry: String,
    val summary: String,
    val pendingCount: Int,
    val pendingSize: String,
    val expired: Boolean,
    val hasPassword: Boolean,
)

/** 把服务端 inboxView 映射为卡片展示数据。 */
internal fun InboxItem.toInboxCard(res: Resources, nowSec: Long): InboxCard {
    val count = pending.size
    val bytes = if (pendingBytes > 0L) pendingBytes else pending.sumOf { it.size }
    return InboxCard(
        id = id,
        title = name.ifBlank { targetVpath },
        target = targetName.ifBlank { targetVpath },
        expiry = inboxExpiryText(expiresAt, nowSec, res),
        summary = res.getString(R.string.inbox_summary, received, count),
        pendingCount = count,
        pendingSize = inboxSizeText(bytes),
        expired = expiresAt > 0L && expiresAt <= nowSec,
        hasPassword = hasPassword,
    )
}

/** 列表 + 待审核视图共用的可变状态。 */
internal class InboxUiState {
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var cards by mutableStateOf<List<InboxCard>>(emptyList())
    var empty by mutableStateOf(false)

    /** 非空时进入待审核视图。 */
    var pendingInbox by mutableStateOf<InboxItem?>(null)
    var pendingSelected by mutableStateOf<Set<String>>(emptySet())
    var busy by mutableStateOf(false)

    fun togglePending(name: String) {
        pendingSelected = if (name in pendingSelected) pendingSelected - name else pendingSelected + name
    }

    fun toggleAllPending() {
        val visible = pendingInbox?.pending?.map { it.name }.orEmpty()
        pendingSelected = inboxToggleAllVisible(visible, pendingSelected)
    }
}
