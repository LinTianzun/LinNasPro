package com.linnaspro.app.ui.space

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.R
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.SpaceMessage
import com.linnaspro.app.refreshHomeData
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.locateMessageSeq
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.deleteSpaceArchive
import com.linnaspro.app.exportSpaceArchive
import com.linnaspro.app.exportSpaceArchives
import com.linnaspro.app.exportSpaceStars
import com.linnaspro.app.fmtTime
import com.linnaspro.app.importSpaceArchivesJson
import com.linnaspro.app.loadArchives
import com.linnaspro.app.loadStarred
import com.linnaspro.app.openChatFromHome
import com.linnaspro.app.openNewConversationSheet
import com.linnaspro.app.openProtoArchiveViewer
import com.linnaspro.app.openProtoRenameArchiveSheet
import com.linnaspro.app.revealMessage
import com.linnaspro.app.senderName
import com.linnaspro.app.showProtoSessionMoreSheet
import com.linnaspro.app.starMessage
import com.linnaspro.app.summaryOf
import com.linnaspro.app.showManage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 原型会话首页:AppBar + 会话/收藏/归档三 Tab + FAB。 */
@Composable
internal fun SpaceHomeScreen(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().background(lin.ink)) {
        SpaceHomeAppBar(a)
        SpaceHomeTabs(a)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Tab 切换带横滑转场:收藏 / 归档退回会话 Tab 时与预测性返回的跟手方向一致(从右往左滑回)。
            AnimatedContent(
                targetState = a.homeTab,
                transitionSpec = {
                    val backToSessions = targetState == SpaceHomeTab.SESSIONS
                    if (backToSessions) {
                        (slideInHorizontally(tween(220)) { -it / 4 } + fadeIn(tween(160))) togetherWith
                            (slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(160)))
                    } else {
                        (slideInHorizontally(tween(220)) { it / 4 } + fadeIn(tween(160))) togetherWith
                            (slideOutHorizontally(tween(220)) { -it / 3 } + fadeOut(tween(160)))
                    }
                },
                label = "spaceHomeTab",
            ) { tab ->
                when (tab) {
                    SpaceHomeTab.SESSIONS -> SpaceSessionList(a)
                    SpaceHomeTab.STARS -> SpaceStarList(a)
                    SpaceHomeTab.ARCHIVES -> SpaceArchiveList(a)
                }
            }
            if (a.homeTab == SpaceHomeTab.SESSIONS) {
                Box(Modifier.fillMaxSize().padding(end = 18.dp, bottom = 20.dp), contentAlignment = Alignment.BottomEnd) {
                    Box(
                        Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.linearGradient(listOf(lin.primary, LinNasAccents.blue)))
                            .clickable { a.openNewConversationSheet() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+", style = LinNasType.headline.copy(color = lin.onPrimary))
                    }
                }
            }
        }
    }
}

@Composable
private fun SpaceHomeAppBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(lin.surface)
            .border(1.dp, lin.outline.copy(alpha = 0.45f))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.space_page_title),
                style = LinNasType.subtitle.copy(color = lin.text),
                maxLines = 1,
            )
            Text(
                stringResource(R.string.space_home_subtitle),
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SpaceIconButton(R.drawable.ic_gear, stringResource(R.string.space_action_settings), { a.showManage() })
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(50))
                .background(Brush.linearGradient(listOf(lin.primary, LinNasAccents.blue))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_user),
                contentDescription = null,
                tint = lin.onPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SpaceHomeTabs(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(lin.surface)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SpaceHomeTabItem(
            label = stringResource(R.string.space_tab_sessions),
            icon = R.drawable.ic_chat,
            active = a.homeTab == SpaceHomeTab.SESSIONS,
            badge = "",
            modifier = Modifier.weight(1f),
        ) { a.homeTab = SpaceHomeTab.SESSIONS }
        SpaceHomeTabItem(
            label = stringResource(R.string.space_tab_stars),
            icon = R.drawable.ic_star,
            active = a.homeTab == SpaceHomeTab.STARS,
            badge = a.starredMessages.size.takeIf { it > 0 }?.toString().orEmpty(),
            modifier = Modifier.weight(1f),
        ) {
            a.homeTab = SpaceHomeTab.STARS
            // 与 Web 对齐：切到收藏页时实时向服务端拉一次，避免只看到进入首页时的旧快照。
            a.lifecycleScope.launch { a.loadStarred(silent = true) }
        }
        SpaceHomeTabItem(
            label = stringResource(R.string.space_tab_archives),
            icon = R.drawable.ic_archive,
            active = a.homeTab == SpaceHomeTab.ARCHIVES,
            badge = a.archives.size.takeIf { it > 0 }?.toString().orEmpty(),
            modifier = Modifier.weight(1f),
        ) {
            a.homeTab = SpaceHomeTab.ARCHIVES
            a.loadArchives()
            a.lifecycleScope.launch { a.loadStarred(silent = true) }
        }
    }
}

@Composable
private fun SpaceHomeTabItem(
    label: String,
    icon: Int,
    active: Boolean,
    badge: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) lin.primary.copy(alpha = 0.14f) else lin.surfaceHigh.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = if (active) lin.primary else lin.textDim,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = LinNasType.bodySmall.copy(color = if (active) lin.primary else lin.textDim),
            maxLines = 1,
        )
        if (badge.isNotBlank()) {
            Spacer(Modifier.width(3.dp))
            SpaceBadge(badge, lin.danger)
        }
    }
}

@Composable
private fun SpaceSessionList(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    if (a.conversations.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.space_conv_no_peers), style = LinNasType.caption.copy(color = lin.textDim))
        }
        return
    }
    val selfLabel = stringResource(R.string.space_self_devices)
    val visible = filterConversations(a.conversations, a.sessionFilter, selfLabel)
    val groups = groupConversations(visible)
    Column(Modifier.fillMaxSize()) {
        // 会话筛选(与 Web 对齐):按标题 / 成员名 / 最近消息摘要匹配,大小写不敏感。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpaceTextField(
                value = a.sessionFilter,
                onValueChange = { a.sessionFilter = it },
                hint = stringResource(R.string.space_sessions_filter_hint),
                modifier = Modifier.weight(1f),
            )
            if (a.sessionFilter.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                SpaceTextButton(
                    stringResource(R.string.space_sessions_filter_clear),
                    { a.sessionFilter = "" },
                )
            }
        }
        if (visible.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.space_sessions_no_match),
                    style = LinNasType.caption.copy(color = lin.textDim),
                )
            }
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            groups.forEach { group ->
                item(key = "hdr-${group.kind}") {
                    Text(
                        stringResource(
                            when (group.kind) {
                                SpaceConversation.SELF -> R.string.space_sessions_group_self
                                SpaceConversation.DIRECT -> R.string.space_sessions_group_direct
                                else -> R.string.space_sessions_group_group
                            },
                        ),
                        style = LinNasType.overline.copy(color = lin.textDim),
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                    )
                }
                items(items = group.items, key = { it.id }) { conv ->
                    SpaceSessionCard(a, conv)
                }
            }
        }
    }
}

@Composable
private fun SpaceSessionCard(a: SpaceActivity, conv: SpaceConversation) {
    val lin = LocalLinNasColors.current
    val online = conversationOnlineCount(conv, a.peers)
    val title = conversationTitle(conv, stringResource(R.string.space_self_devices))
    val active = if (a.activeConv.isBlank()) conv.isSelf else a.activeConv == conv.id
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (active) lin.primary.copy(alpha = 0.10f) else lin.surface)
            .border(1.dp, if (active) lin.primary.copy(alpha = 0.4f) else lin.outline, shape)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val iconColors = when {
            conv.isSelf -> listOf(lin.primary, LinNasAccents.blue)
            conv.isGroup -> listOf(LinNasAccents.lilac, lin.primary)
            else -> listOf(LinNasAccents.green, LinNasAccents.teal)
        }
        Box {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Brush.linearGradient(iconColors)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title.take(1),
                    style = LinNasType.subtitle.copy(color = lin.onPrimary),
                )
            }
            if (online > 0) {
                Box(
                    Modifier
                        .size(11.dp)
                        .align(Alignment.BottomEnd)
                        .clip(RoundedCornerShape(50))
                        .background(lin.success)
                        .border(2.dp, lin.surface, RoundedCornerShape(50)),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(
            Modifier
                .weight(1f)
                .clickable { a.openChatFromHome(conv) },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = LinNasType.bodySmall.copy(color = lin.text),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (conv.pinned) {
                    Spacer(Modifier.width(4.dp))
                    SpaceBadge(stringResource(R.string.space_pinned), lin.primary.copy(alpha = 0.16f), lin.primary)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    spaceConvTimeLabel(conv.updated),
                    style = LinNasType.overline.copy(color = lin.textDim),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    conversationSubtitle(conv).ifBlank { stringResource(R.string.ui_no_messages_yet) },
                    style = LinNasType.overline.copy(color = lin.textDim),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (conv.unread > 0) {
                    Spacer(Modifier.width(6.dp))
                    SpaceBadge(unreadBadge(conv.unread), lin.danger)
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        SpaceIconButton(R.drawable.ic_more, stringResource(R.string.ui_attachment_actions), { showProtoSessionMoreSheet(a, conv) }, tint = lin.textDim)
    }
}

@Composable
private fun SpaceStarList(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    if (a.starredMessages.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (a.starredError.isNotBlank()) {
                    // 读取失败时给出原因与重试入口，不再静默显示成「暂无收藏」。
                    Text(
                        stringResource(R.string.space_stars_load_failed, a.starredError),
                        style = LinNasType.bodySmall.copy(color = lin.text),
                    )
                    Spacer(Modifier.height(6.dp))
                    SpaceTextButton(stringResource(R.string.home_retry), { a.lifecycleScope.launch { a.loadStarred() } })
                } else {
                    Text(stringResource(R.string.space_home_stars_empty), style = LinNasType.bodySmall.copy(color = lin.text))
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.space_home_star_hint), style = LinNasType.overline.copy(color = lin.textDim))
                }
            }
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.space_home_current_stars, a.starredMessages.size),
                    style = LinNasType.bodySmall.copy(color = lin.text),
                    modifier = Modifier.weight(1f),
                )
                SpaceTextButton(stringResource(R.string.action_export), { a.exportSpaceStars() })
            }
        }
        items(items = a.starredMessages, key = { it.seq }) { m ->
            SpaceSideCard(
                icon = R.drawable.ic_star,
                text = a.summaryOf(m).ifBlank { stringResource(R.string.ui_attachment) },
                meta = a.senderName(m) + " · " + a.fmtTime(m.created),
                onOpen = { openStarredMessage(a, m) },
                actions = {
                    SpaceIconButton(R.drawable.ic_star, stringResource(R.string.space_action_unstar), { a.starMessage(m, false) }, tint = LinNasAccents.amber)
                },
            )
        }
    }
}

@Composable
private fun SpaceArchiveList(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            a.lifecycleScope.launch {
                val text = try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }
                } catch (_: Exception) {
                    null
                }
                if (text != null) a.importSpaceArchivesJson(text)
                else a.toast(a.getString(R.string.space_archive_import_invalid))
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        // 标题栏常驻:没有归档时也能导入(Web 导出 / Android 导出的 JSON 互通)。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.space_home_current_archives, a.archives.size),
                style = LinNasType.bodySmall.copy(color = lin.text),
                modifier = Modifier.weight(1f),
            )
            SpaceTextButton(stringResource(R.string.space_archive_import), {
                importer.launch(arrayOf("application/json", "text/plain", "*/*"))
            })
            SpaceTextButton(stringResource(R.string.space_action_export_all), { a.exportSpaceArchives() })
        }
        if (a.archives.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.space_home_archive_empty), style = LinNasType.bodySmall.copy(color = lin.text))
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.space_home_archive_hint), style = LinNasType.overline.copy(color = lin.textDim))
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = a.archives, key = { it.id }) { archive ->
                    SpaceSideCard(
                        icon = R.drawable.ic_archive,
                        text = archive.title + " (${archive.items.size})",
                        meta = spaceArchiveTimeLabel(archive.created),
                        onOpen = { openProtoArchiveViewer(a, archive) },
                        actions = {
                            SpaceIconButton(R.drawable.ic_edit, stringResource(R.string.action_rename), { openProtoRenameArchiveSheet(a, archive.id) }, tint = lin.textDim)
                            SpaceIconButton(R.drawable.ic_upload, stringResource(R.string.action_export), { a.exportSpaceArchive(archive) }, tint = lin.textDim)
                            SpaceIconButton(R.drawable.ic_trash_bin, stringResource(R.string.action_delete), { a.deleteSpaceArchive(archive.id) }, tint = lin.danger)
                        },
                    )
                }
            }
        }
    }
}

/** 归档创建时间标签（与 Web 侧栏 prettyTime 一致：M/d）。 */
private fun spaceArchiveTimeLabel(sec: Long): String {
    if (sec <= 0) return ""
    return java.text.SimpleDateFormat("M/d", java.util.Locale.getDefault()).format(java.util.Date(sec * 1000))
}

@Composable
private fun SpaceSideCard(
    icon: Int,
    text: String,
    onOpen: () -> Unit,
    actions: @Composable () -> Unit,
    meta: String = "",
) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline, RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = lin.primary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Column(
            Modifier
                .weight(1f)
                .clickable(onClick = onOpen),
        ) {
            Text(
                text,
                style = LinNasType.bodySmall.copy(color = lin.text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    meta,
                    style = LinNasType.overline.copy(color = lin.textDim),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            actions()
        }
    }
}

private fun openStarredMessage(a: SpaceActivity, m: SpaceMessage) {
    a.lifecycleScope.launch {
        // 以收藏列表加载时的会话为准;会话列表尚未拉取/已过期时先刷新一次,避免误回落到自会话或报错。
        var conv = starredTargetConv(a)
        if (conv == null) {
            a.refreshHomeData(silent = true)
            conv = starredTargetConv(a)
        }
        if (conv == null) {
            a.toast(a.getString(R.string.ui_original_message_not_found))
            return@launch
        }
        a.openChatFromHome(conv)
        // 无论是否需要切换会话,都等当前会话最新一页加载完再定位:
        // 固定延时在慢网下会抢跑导致跳转失败/报错。
        val deadline = android.os.SystemClock.uptimeMillis() + 4000
        while (a.activeConv != conv.id || !a.loaded) {
            if (android.os.SystemClock.uptimeMillis() > deadline) break
            delay(40)
        }
        if (a.activeConv != conv.id) return@launch
        a.locateMessageSeq(m.seq)
    }
}

private fun starredTargetConv(a: SpaceActivity): SpaceConversation? {
    val list = a.conversations
    val targetId = a.starredConv
    if (targetId.isNotBlank()) return list.firstOrNull { it.id == targetId }
    return list.firstOrNull { it.id == a.activeConv } ?: list.firstOrNull { it.isSelf }
}
