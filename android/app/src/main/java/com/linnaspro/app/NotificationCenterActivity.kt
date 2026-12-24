package com.linnaspro.app

import androidx.compose.runtime.mutableIntStateOf

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.linnaspro.app.ui.notify.NotifyFilter
import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.ui.notify.NotifyItem
import com.linnaspro.app.ui.notify.NotifyLinkTarget
import com.linnaspro.app.ui.notify.NotificationPage
import com.linnaspro.app.ui.notify.notifyIsUnread
import com.linnaspro.app.ui.notify.notifyLinkTarget
import com.linnaspro.app.ui.notify.notifySort
import com.linnaspro.app.ui.notify.notifyUnreadCount
import com.linnaspro.app.ui.settings.PreferencesActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 通知中心。数据来自 GET /api/notifications,已读走 POST /api/notifications/ack。
 * 页面骨架/loading/错误/筛选状态都在本类,纯逻辑(排序/未读/筛选/link 映射)在 ui/notify/NotificationLogic.kt,
 * 视觉在 ui/notify/NotificationScreens.kt。
 */
class NotificationCenterActivity : ScreenScaffold() {

    private var items by mutableStateOf<List<NotifyItem>>(emptyList())
    private var unread by mutableIntStateOf(0)
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)
    private var filter by mutableStateOf(NotifyFilter.All)

    /** 每次刷新的令牌:慢响应晚到时不能覆盖更新的结果或错误状态。 */
    private var loadToken = 0

    override fun title(): String = getString(R.string.notify_center_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        addHeaderAction(getString(R.string.notify_mark_all_read)) { markAllRead() }
        composeScreen {
            NotificationPage(
                items = items,
                unread = unread,
                loading = loading,
                error = error,
                filter = filter,
                onFilter = { filter = it },
                onOpen = { open(it) },
                onAck = { markRead(it) },
            )
        }
        load()
    }

    private fun load() {
        loading = true
        error = null
        val token = ++loadToken
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.notifications() } }
            if (token != loadToken) return@launch
            result.onSuccess { page ->
                items = notifySort(page.items)
                unread = page.unread
                loading = false
            }.onFailure { e ->
                ErrorText.logError(e)
                error = ErrorText.friendlyText(applicationContext, e, R.string.notify_read_failed_body)
                loading = false
            }
        }
    }

    /** 单条已读:优先服务端 ack;接口缺失/失败时本地置已读并提示降级。 */
    private fun markRead(item: NotifyItem) {
        if (!notifyIsUnread(item)) return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.ackNotifications(listOf(item.id)) }
            }
            ok.onSuccess { newUnread ->
                applyAcked(setOf(item.id), newUnread)
            }.onFailure { e ->
                applyAcked(setOf(item.id), null)
                val code = (e as? ApiException)?.code
                toast(
                    if (code == 404) getString(R.string.notify_ack_unsupported)
                    else getString(R.string.notify_ack_failed),
                )
            }
        }
    }

    private fun markAllRead() {
        val unreadIds = items.filter { notifyIsUnread(it) }.map { it.id }.toSet()
        if (unreadIds.isEmpty()) return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.ackNotifications(emptyList(), all = true) }
            }
            ok.onSuccess { newUnread -> applyAcked(unreadIds, newUnread) }
                .onFailure { e ->
                    applyAcked(unreadIds, null)
                    val code = (e as? ApiException)?.code
                    toast(
                        if (code == 404) getString(R.string.notify_ack_unsupported)
                        else getString(R.string.notify_ack_failed),
                    )
                }
        }
    }

    /** 把一组 id 标为已读;[serverUnread] 为服务端回传的全类型未读数(null 表示本地推算)。 */
    private fun applyAcked(ids: Set<String>, serverUnread: Int?) {
        items = items.map { if (it.id in ids) it.copy(acked = true) else it }
        unread = serverUnread ?: notifyUnreadCount(items)
    }

    /** 点击行:按 link 映射跳转,未知链接忽略。 */
    private fun open(item: NotifyItem) {
        val intent = when (notifyLinkTarget(item.link)) {
            NotifyLinkTarget.Storage -> Intent(this, StorageActivity::class.java)
            NotifyLinkTarget.Settings -> Intent(this, PreferencesActivity::class.java)
            NotifyLinkTarget.Devices -> Intent(this, DevicesActivity::class.java)
            NotifyLinkTarget.Search -> Intent(this, SearchActivity::class.java)
            NotifyLinkTarget.Browse -> {
                InternalNav.requestOpenFilesTab()
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            NotifyLinkTarget.None -> null
        } ?: return
        startActivity(intent)
    }
}