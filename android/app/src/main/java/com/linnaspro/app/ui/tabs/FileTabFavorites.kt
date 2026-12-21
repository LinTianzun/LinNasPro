package com.linnaspro.app.ui.tabs

import com.linnaspro.app.Entry
import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.FavoritesStore
import com.linnaspro.app.FileFormat
import com.linnaspro.app.R
import com.linnaspro.app.SearchActivity
import com.linnaspro.app.ServerFavorites
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetSection
import com.linnaspro.app.ui.sheet.ListSheetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 收藏 / 最近 / 内容搜索 / 搜索历史(从 FileTabController.kt 拆出,纯搬运,无行为变更)
    // ---------- 收藏 / 最近 / 搜索历史 / 筛选 ----------

    fun FileTabController.showFavoritesAndRecents() {
        // 只展示普通存储库(/libN/...)的数据:保险箱的收藏/最近由保险箱页面单独维护,
        // 这里再做一次路径过滤,避免历史版本残留数据混入普通界面。
        host.launch {
            val favs = ServerFavorites.list(ctx, host.client)
            val recentsRaw = FavoritesStore.recents(ctx).filter { it.vpath.startsWith("/lib") }
            if (favs.isEmpty() && recentsRaw.isEmpty()) { host.toast(ctx.getString(R.string.ft_no_favorites_recents)); return@launch }
            // 与首页一致:「不在媒体库展示」的文件不进「最近」「继续观看」
            val libs = withContext(Dispatchers.IO) {
                runCatching { host.repo.libs() }.getOrDefault(emptyList())
            }
            val recents = recentsRaw.filterNot { com.linnaspro.app.ui.home.isMediaHidden(libs, it.vpath) }
            // 服务端「最近播放」按账号保存,换设备也能接着看;失败则只展示本地记录。
            val played = withContext(Dispatchers.IO) {
                runCatching { host.repo.playbackRecent(20) }.getOrDefault(emptyList())
            }.filter { it.vpath.startsWith("/lib") }
                .filterNot { com.linnaspro.app.ui.home.isMediaHidden(libs, it.vpath) }
            fun open(r: FavoritesStore.Ref) {
                if (r.vpath.isNotBlank()) {
                    if (r.isDir) { pathState.clearCrumbs(); navigateTo(r.vpath) }
                    else openFile(Entry(r.name, false, 0L, 0L, r.vpath))
                }
            }
            val rows = mutableListOf<ListSheetRow>()
            val sections = mutableListOf<ListSheetSection>()
            if (favs.isNotEmpty()) {
                sections += ListSheetSection(ctx.getString(R.string.action_favorite))
                favs.forEach { r ->
                    rows += ListSheetRow(
                        title = r.name,
                        iconRes = R.drawable.ic_file,
                        onClick = { open(r) },
                    )
                }
            }
            if (recents.isNotEmpty()) {
                sections += ListSheetSection(ctx.getString(R.string.vault_recent))
                recents.forEach { r ->
                    rows += ListSheetRow(
                        title = r.name,
                        iconRes = R.drawable.ic_history,
                        onClick = { open(r) },
                    )
                }
            }
            if (played.isNotEmpty()) {
                sections += ListSheetSection(ctx.getString(R.string.ft_section_continue))
                played.forEach { p ->
                    val name = p.vpath.trimEnd('/').substringAfterLast('/').ifBlank { p.vpath }
                    val value = if (p.duration > 0) {
                        ctx.getString(R.string.ft_watched_progress, fmtClock(p.position), fmtClock(p.duration))
                    } else ctx.getString(R.string.ft_watched, fmtClock(p.position))
                    rows += ListSheetRow(
                        title = name,
                        subtitle = fmtRecentTime(p.updated),
                        value = value,
                        iconRes = R.drawable.ic_play,
                        onClick = { openFile(Entry(name, false, 0L, 0L, p.vpath)) },
                    )
                }
            }
            listSheet = ListSheetState(
                title = ctx.getString(R.string.vault_favorites_recent),
                sections = sections,
                rows = rows,
                closeLabel = ctx.getString(R.string.action_close),
                clearLabel = if (recents.isNotEmpty()) ctx.getString(R.string.vault_clear_recent) else null,
                onClear = if (recents.isNotEmpty()) {
                    {
                        host.launch {
                            FavoritesStore.clearRecents(ctx)
                            host.toast(ctx.getString(R.string.ft_recents_cleared))
                        }
                    }
                } else null,
            )
            installOverlayHost()
        }
    }

    /** 内容搜索:在服务端已索引的文本文件正文里搜关键词(需服务端内容索引开启)。 */
    fun FileTabController.showContentSearch() {
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.ft_content_search),
            subtitle = ctx.getString(R.string.ft_content_search_sub),
            hint = ctx.getString(R.string.ft_keyword_hint),
            // 关键词至少 2 个字:不满足就留在弹层里给提示,不要弹完就消失。
            validate = { q -> if (q.length < 2) ctx.getString(R.string.ft_need_two_chars) else null },
            confirmLabel = ctx.getString(R.string.action_search),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { raw ->
                val q = raw.trim()
                runContentSearch(q)
            },
        )
        installOverlayHost()
    }

    internal fun FileTabController.runContentSearch(q: String) {
        host.launch {
            val hits = try {
                host.repo.searchContent(q)
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.ft_search_failed, ErrorText.reason(ctx, e)))
                return@launch
            }
            listSheet = ListSheetState(
                title = ctx.getString(R.string.ft_search_result_title, q),
                subtitle = ctx.getString(R.string.ft_search_hits, hits.size),
                rows = hits.take(50).map { h ->
                    val snippet = h.snippets.firstOrNull()?.replace('\n', ' ')?.trim()
                    ListSheetRow(
                        title = h.name,
                        subtitle = snippet?.take(80) ?: h.vpath,
                        value = FileFormat.size(h.size),
                        iconRes = R.drawable.ic_file,
                        onClick = { openFile(Entry(h.name, false, h.size, 0L, h.vpath)) },
                    )
                },
                emptyText = if (hits.isEmpty()) ctx.getString(R.string.ft_search_no_hits) else null,
                closeLabel = ctx.getString(R.string.action_close),
            )
            installOverlayHost()
        }
    }

    fun FileTabController.showSearchHistory() {
        host.launch {
            val hist = FavoritesStore.searchHistory(ctx)
            if (hist.isEmpty()) { host.toast(ctx.getString(R.string.ft_no_search_history)); return@launch }
            listSheet = ListSheetState(
                title = ctx.getString(R.string.ft_search_history),
                rows = hist.map { q ->
                    // 历史词直接进搜索页并预填,不再写回一个隐形的本地过滤状态。
                    ListSheetRow(
                        title = q,
                        iconRes = R.drawable.ic_history,
                        onClick = { SearchActivity.start(ctx, q) },
                    )
                },
                closeLabel = ctx.getString(R.string.action_close),
                clearLabel = ctx.getString(R.string.action_clear),
                onClear = {
                    host.launch {
                        FavoritesStore.clearSearch(ctx)
                        host.toast(ctx.getString(R.string.ft_history_cleared))
                    }
                },
            )
            installOverlayHost()
        }
    }
