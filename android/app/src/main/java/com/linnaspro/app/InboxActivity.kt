package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.inbox.InboxPendingScreen
import com.linnaspro.app.ui.inbox.InboxScreen
import com.linnaspro.app.ui.inbox.InboxUiState
import com.linnaspro.app.ui.inbox.toInboxCard
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 上传收集箱(管理端):创建、查看、复制链接 / 二维码、查看待审核、归档或丢弃、删除。
 *
 * 收集箱是给匿名访客的「只上传、不浏览」入口,公开页 `/c/<id>`;访客上传先落到服务端待审核区,
 * 本机用户审核后归档到创建时选定的目标目录。
 *
 * 本文件只放状态机与页面骨架;数据访问、创建流程与动作分别在
 * [ClientInbox.kt]、[InboxCreate.kt]、[InboxActions.kt];版式在 `ui/inbox/`。
 */
class InboxActivity : AppCompatActivity() {

    internal val client = LinNasProClient()
    internal val ui = InboxUiState()
    internal val sheets = SheetHost(this)

    /** 最近一次拉取到的原始列表,打开待审核视图时按 id 取回完整对象。 */
    internal var items: List<InboxItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        // 收集箱链接本身就是「可上传」凭据,禁止截屏 / 录屏。
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        Prefs.init(applicationContext)

        setContent {
            LinNasTheme {
                val pending = ui.pendingInbox
                if (pending != null) {
                    InboxPendingScreen(
                        state = ui,
                        onBack = { closePending() },
                        onToggle = { ui.togglePending(it) },
                        onToggleAll = { ui.toggleAllPending() },
                        onArchive = { confirmArchiveSelected() },
                        onDiscard = { confirmDiscardSelected() },
                    )
                } else {
                    InboxScreen(
                        state = ui,
                        onBack = { finish() },
                        onCreate = { onNewClicked() },
                        onCopy = { card -> copyInboxLink(card.id) },
                        onQr = { card -> showInboxQr(card.id, card.title) },
                        onPending = { card -> openPending(card.id) },
                        onDelete = { card -> confirmDeleteInbox(card.id, card.title) },
                        onEdit = { card -> openEditInbox(card.id) },
                        onFilter = { card -> ui.filterInboxId = if (ui.filterInboxId == card.id) "" else card.id },
                        onArchiveRow = { row -> confirmArchiveRow(row) },
                        onDiscardRow = { row -> confirmDiscardRow(row) },
                        onRestoreRow = { row -> confirmRestoreRow(row) },
                        onDetail = { row -> showInboxDetail(row) },
                        onLocate = { row -> locateInboxRecord(row) },
                        onArchiveAll = { inboxId -> confirmArchiveAll(inboxId) },
                    )
                }
            }
        }
        loadList()
    }

    private fun onNewClicked() {
        if (!canWrite()) {
            toast(getString(R.string.ui_read_only_users_can_t))
            return
        }
        openCreateFlow()
    }

    internal fun canWrite(): Boolean = ServerConfig.sessionRole != "viewer"

    internal fun toast(msg: String) = Snack.show(msg)

    /** 收集箱公开页链接: `<base>/c/<id>`。 */
    internal fun inboxUrl(id: String): String =
        ServerConfig.baseUrl.trimEnd('/') + "/c/" + id

    internal fun loadList() {
        ui.loading = true
        ui.error = null
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { client.inboxList() }
            } catch (e: Exception) {
                ui.loading = false
                ui.error = getString(R.string.inbox_load_failed, ErrorText.reason(applicationContext, e))
                toast(ui.error.orEmpty())
                return@launch
            }
            applyItems(list)
        }
    }

    internal fun applyItems(list: List<InboxItem>) {
        items = list
        val now = System.currentTimeMillis() / 1000L
        ui.items = list
        ui.nowSec = now
        ui.cards = list.map { it.toInboxCard(resources, now) }
        if (list.none { it.id == ui.filterInboxId }) ui.filterInboxId = ""
        ui.empty = list.isEmpty()
        ui.loading = false
        ui.error = null
    }

    /** 静默重新拉取列表并刷新（不切加载态）；[keepPending] 时同步刷新已打开的待审核视图。 */
    internal fun reload(keepPending: Boolean = false) {
        val current = if (keepPending) ui.pendingInbox?.id else null
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { client.inboxList() }
            } catch (e: Exception) {
                toast(getString(R.string.inbox_load_failed, ErrorText.reason(applicationContext, e)))
                return@launch
            }
            applyItems(list)
            if (keepPending) {
                ui.pendingInbox = list.firstOrNull { it.id == current }
                ui.pendingSelected = emptySet()
            }
        }
    }

    internal fun openPending(id: String) {
        val item = items.firstOrNull { it.id == id } ?: return
        ui.pendingInbox = item
        ui.pendingSelected = emptySet()
    }

    internal fun closePending() {
        ui.pendingInbox = null
        ui.pendingSelected = emptySet()
    }

    /** 归档 / 丢弃后重新拉列表并回到同一收集箱的待审核视图。 */
    internal fun refreshPending() {
        val current = ui.pendingInbox ?: return
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { client.inboxList() }
            } catch (e: Exception) {
                toast(getString(R.string.inbox_load_failed, ErrorText.reason(applicationContext, e)))
                return@launch
            }
            applyItems(list)
            ui.pendingInbox = list.firstOrNull { it.id == current.id }
            ui.pendingSelected = emptySet()
        }
    }
}
