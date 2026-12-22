package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.space.SpaceArchive
import com.linnaspro.app.ui.space.SpaceAvatar
import com.linnaspro.app.ui.space.SpaceBottomSheet
import com.linnaspro.app.ui.space.SpaceHomeTab
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SpaceSheetAction
import com.linnaspro.app.ui.space.SpaceSheetSection
import com.linnaspro.app.ui.space.SpaceQuoteNode
import com.linnaspro.app.ui.space.buildSpaceQuoteForest
import com.linnaspro.app.ui.space.collectSpaceFileEntries
import com.linnaspro.app.ui.space.conversationTitle
import com.linnaspro.app.ui.space.formatFileSize
import com.linnaspro.app.ui.space.parseDeviceMember
import com.linnaspro.app.ui.space.spaceQuoteAncestors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 会话卡片的更多面板:置顶 / 标未读 / 导出 / 清空消息。 */
internal fun showProtoSessionMoreSheet(a: SpaceActivity, conv: SpaceConversation) {
    val title = conversationTitle(conv, a.getString(R.string.space_self_devices))
    a.sheets.show {
        SpaceBottomSheet(title, a.getString(R.string.ui_attachment_actions), { a.sheets.dismiss() }) {
            SpaceSheetAction(
                label = a.getString(if (conv.pinned) R.string.space_conv_unpin else R.string.space_conv_pin),
                iconRes = R.drawable.ic_upload,
                onClick = { a.sheets.dismiss(); a.toggleConvPin(conv) },
            )
            SpaceSheetAction(
                label = a.getString(R.string.space_conv_mark_unread),
                iconRes = R.drawable.ic_history,
                onClick = { a.sheets.dismiss(); a.markConvUnread(conv) },
            )
            if (!conv.isSelf) {
                // 与 Web 会话菜单对齐：重命名 / 退出 / 删除（self 会话不提供这三项）。
                SpaceSheetAction(
                    label = a.getString(R.string.action_rename),
                    iconRes = R.drawable.ic_edit,
                    onClick = { a.sheets.dismiss(); a.renameConversation(conv) },
                )
            }
            SpaceSheetAction(
                label = a.getString(R.string.action_export),
                iconRes = R.drawable.ic_upload,
                onClick = { a.sheets.dismiss(); a.exportConversationHistory(conv) },
            )
            SpaceSheetAction(
                label = a.getString(R.string.space_clear_messages_title),
                iconRes = R.drawable.ic_trash_bin,
                destructive = true,
                onClick = { a.sheets.dismiss(); a.confirmClearConversation(conv) },
            )
            if (!conv.isSelf) {
                SpaceSheetAction(
                    label = a.getString(R.string.space_conv_leave),
                    iconRes = R.drawable.ic_rotate,
                    destructive = true,
                    onClick = { a.sheets.dismiss(); a.leaveConversation(conv) },
                )
                SpaceSheetAction(
                    label = a.getString(R.string.action_delete),
                    iconRes = R.drawable.ic_trash_bin,
                    destructive = true,
                    onClick = { a.sheets.dismiss(); a.deleteConversation(conv) },
                )
            }
        }
    }
}

/** 聊天页更多面板:落盘信息 / 成员 / 系统消息 / 收藏归档 / 空间设置。 */
internal fun showProtoChatMoreSheet(a: SpaceActivity) {
    val title = a.convTitleText.ifBlank { a.getString(R.string.space_self_devices) }
    a.sheets.show {
        SpaceBottomSheet(title, a.getString(R.string.ui_attachment_actions), { a.sheets.dismiss() }) {
            SpaceSheetAction(a.getString(R.string.space_more_storage), R.drawable.ic_folder, { showProtoStorageSheet(a) })
            // 与 Web 顶栏「文件」对齐：按类型分组列出本会话所有附件。
            SpaceSheetAction(a.getString(R.string.space_files_title), R.drawable.ic_library, { a.sheets.dismiss(); a.openFiles() })
            SpaceSheetAction(a.getString(R.string.space_more_members), R.drawable.ic_users, { showProtoMembersSheet(a) })
            // 与 Web 顶栏「合并记录」对齐:整会话线性记录 + 引用树查看器。
            SpaceSheetAction(a.getString(R.string.space_merge_records), R.drawable.ic_history, { a.sheets.dismiss(); showSpaceRecordsSheet(a) })
            SpaceSheetAction(
                a.getString(if (a.showSystemMessages) R.string.space_more_system_hide else R.string.space_more_system_show),
                R.drawable.ic_list,
                { a.showSystemMessages = !a.showSystemMessages; a.sheets.dismiss() },
            )
            // 收藏 / 归档统一走首页的收藏 Tab（与 Web 侧栏面板同一套信息与操作），不再维护第二份只读列表。
            SpaceSheetAction(a.getString(R.string.space_more_stars_archives), R.drawable.ic_star, {
                a.sheets.dismiss()
                a.backToSpaceHome()
                a.homeTab = SpaceHomeTab.STARS
                a.lifecycleScope.launch { a.loadStarred(silent = true) }
            })
            SpaceSheetAction(a.getString(R.string.space_action_settings), R.drawable.ic_gear, { a.sheets.dismiss(); a.showManage() })
        }
    }
}

/** 消息长按操作:原型顺序与语义,真实动作复用现有服务端交互。 */
internal fun showProtoMessageActions(a: SpaceActivity, m: SpaceMessage) {
    a.sheets.show {
        SpaceBottomSheet(a.getString(R.string.ui_message_actions), a.summaryOf(m).take(40), { a.sheets.dismiss() }) {
            SpaceSheetAction(a.getString(R.string.ui_copy_text), R.drawable.ic_file, {
                a.sheets.dismiss(); a.copyText(m)
            })
            SpaceSheetAction(a.getString(R.string.ui_reply), R.drawable.ic_chat, {
                a.sheets.dismiss(); a.startReply(m)
            })
            SpaceSheetAction(a.getString(R.string.space_multi_merge_forward), R.drawable.ic_transfer, {
                a.sheets.dismiss(); showProtoMergeForwardSheet(a, listOf(m.seq))
            })
            SpaceSheetAction(a.getString(R.string.space_thread_badge), R.drawable.ic_history, {
                a.sheets.dismiss(); showProtoThreadSheet(a, m)
            })
            SpaceSheetAction(
                a.getString(if (m.starred) R.string.space_unstar else R.string.space_star),
                R.drawable.ic_star,
                { a.sheets.dismiss(); a.starMessage(m, !m.starred) },
            )
            SpaceSheetAction(
                a.getString(if (m.pinned) R.string.space_unpin else R.string.space_pin),
                R.drawable.ic_upload,
                { a.sheets.dismiss(); a.pinMessage(m, !m.pinned) },
            )
            if (m.attachments.isNotEmpty()) {
                SpaceSheetAction(a.getString(R.string.ui_save_to_library), R.drawable.ic_library, {
                    a.sheets.dismiss(); a.showAttachmentActions(m.attachments.first())
                })
            }
            SpaceSheetAction(a.getString(R.string.ui_multi_select_copy), R.drawable.ic_sheet_check, {
                a.sheets.dismiss(); a.enterSelect(m.seq)
            })
            if (a.isMine(m) && !m.recalled) {
                SpaceSheetAction(a.getString(R.string.space_recall), R.drawable.ic_rotate, {
                    a.sheets.dismiss(); a.recallMessage(m)
                })
            }
            SpaceSheetAction(
                a.getString(R.string.action_delete),
                R.drawable.ic_trash_bin,
                { a.sheets.dismiss(); a.confirmDelete(m) },
                destructive = true,
            )
        }
    }
}

/** 合并转发:确认所选消息后选择目标会话真正转发(复用服务端 /api/space/messages/forward)。 */
internal fun showProtoMergeForwardSheet(a: SpaceActivity, seqs: List<Long> = a.messages.filter { it.seq in a.selectedSeqs }.map { it.seq }) {
    val picked = a.messages.filter { it.seq in seqs }
    if (picked.isEmpty()) {
        a.toast(a.getString(R.string.space_bulk_nothing))
        return
    }
    a.sheets.show {
        SpaceBottomSheet(a.getString(R.string.space_multi_merge_forward), a.getString(R.string.space_count_messages, picked.size), { a.sheets.dismiss() }) {
            SpaceSheetSection(a.getString(R.string.space_bulk_forward_title)) {
                picked.take(6).forEach { m ->
                    Text(
                        "${a.senderName(m)}：${a.summaryOf(m).take(50)}",
                        style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            SpaceSheetAction(
                a.getString(R.string.space_multi_merge_forward),
                R.drawable.ic_transfer,
                { a.sheets.dismiss(); a.forwardSeqs(picked.map { it.seq }) },
            )
        }
    }
}

/** 合并记录查看器:线性记录 + 引用树两个 Tab(与 Web「合并记录」同一套数据口径)。 */
internal fun showSpaceRecordsSheet(a: SpaceActivity) {
    val records = a.messages.sortedBy { it.seq }
    val forest = buildSpaceQuoteForest(a.messages)
    a.sheets.show {
        var tree by remember { mutableStateOf(false) }
        SpaceBottomSheet(
            a.getString(R.string.space_merge_records),
            a.getString(R.string.space_count_messages, records.size),
            { a.sheets.dismiss() },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProtoViewerTab(a.getString(R.string.space_merge_records), !tree) { tree = false }
                ProtoViewerTab(a.getString(R.string.space_thread_badge), tree) { tree = true }
            }
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (records.isEmpty()) {
                    Text(
                        a.getString(R.string.space_thread_empty),
                        style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim),
                    )
                } else if (tree) {
                    forest.forEach { node -> QuoteTreeNode(a, node, 0L, emptySet()) }
                } else {
                    records.forEach { m ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                                .background(LocalLinNasColors.current.surfaceHigh)
                                .clickable { a.sheets.dismiss(); a.revealMessage(m.seq) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                "#${m.seq} · ${a.senderName(m)} · ${a.fmtTime(m.created)}",
                                style = LinNasType.overline.copy(color = LocalLinNasColors.current.primary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                a.summaryOf(m),
                                style = LinNasType.bodySmall.copy(color = LocalLinNasColors.current.text),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

/** 引用树:构建当前会话的完整引用森林,高亮当前消息及其祖先链,点击节点可定位到原消息。 */
internal fun showProtoThreadSheet(a: SpaceActivity, m: SpaceMessage) {
    val forest = buildSpaceQuoteForest(a.messages)
    val ancestors = spaceQuoteAncestors(a.messages, m.seq)
    a.sheets.show {
        SpaceBottomSheet(
            a.getString(R.string.space_thread_tree_title),
            a.getString(R.string.space_thread_locate, m.seq),
            { a.sheets.dismiss() },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (forest.isEmpty()) {
                    Text(
                        a.getString(R.string.space_thread_empty),
                        style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim),
                    )
                } else {
                    forest.forEach { node -> QuoteTreeNode(a, node, m.seq, ancestors) }
                }
            }
        }
    }
}

/** 引用树单行:按层级缩进;当前节点主色高亮,祖先链浅高亮。 */
@Composable
private fun QuoteTreeNode(a: SpaceActivity, node: SpaceQuoteNode, focusSeq: Long, ancestors: Set<Long>) {
    val lin = LocalLinNasColors.current
    val isFocus = node.seq == focusSeq
    val isAncestor = node.seq in ancestors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = (node.depth.coerceAtMost(6) * 14).dp, bottom = 6.dp)
            .clip(RoundedCornerShape(LinNasRadius.SM.dp))
            .background(
                when {
                    isFocus -> lin.primary.copy(alpha = 0.14f)
                    isAncestor -> lin.primary.copy(alpha = 0.06f)
                    else -> lin.surfaceHigh
                },
            )
            .clickable { a.sheets.dismiss(); a.revealMessage(node.seq) }
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(
            "#${node.seq} · ${a.senderName(node.message)} · ${a.fmtTime(node.message.created)}",
            style = LinNasType.overline.copy(color = if (isFocus || isAncestor) lin.primary else lin.textDim),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            a.summaryOf(node.message),
            style = LinNasType.bodySmall.copy(color = lin.text),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    node.children.forEach { child -> QuoteTreeNode(a, child, focusSeq, ancestors) }
}

/** 归档查看器:线性记录 + 引用树两个 Tab(树视图为只读展示)。 */
internal fun openProtoArchiveViewer(a: SpaceActivity, archive: SpaceArchive) {
    a.sheets.show {
        var tree by remember { mutableStateOf(false) }
        SpaceBottomSheet(archive.title, a.getString(R.string.space_count_items, archive.items.size), { a.sheets.dismiss() }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProtoViewerTab(a.getString(R.string.space_bulk_forward), !tree) { tree = false }
                    ProtoViewerTab(a.getString(R.string.space_thread_badge), tree) { tree = true }
                }
                Spacer(Modifier.height(8.dp))
                archive.items.forEach { item ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                            .background(LocalLinNasColors.current.surfaceHigh)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text("${item.sender} · ${item.device} · ${item.time}", style = LinNasType.overline.copy(color = LocalLinNasColors.current.primary))
                        Text(item.text, style = LinNasType.bodySmall.copy(color = LocalLinNasColors.current.text))
                        if (tree) {
                            Text(
                                a.getString(R.string.space_thread_badge) + " · " + item.quote.ifBlank { "-" },
                                style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun ProtoViewerTab(label: String, active: Boolean, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Text(
        label,
        style = LinNasType.overline.copy(color = if (active) lin.onPrimary else lin.textDim),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) lin.primary else lin.surfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

internal fun openProtoRenameArchiveSheet(a: SpaceActivity, id: String) {
    val current = a.archives.firstOrNull { it.id == id }?.title.orEmpty()
    a.sheets.show {
        FormSheet(
            state = FormSheetState(
                title = a.getString(R.string.action_rename),
                fields = listOf(com.linnaspro.app.ui.sheet.FormField(hint = a.getString(R.string.space_conv_rename_hint), initial = current)),
                actions = listOf(
                    FormAction(a.getString(R.string.action_save), FormActionStyle.Primary) { values, _ ->
                        a.sheets.dismiss()
                        a.renameSpaceArchive(id, values.firstOrNull().orEmpty())
                    },
                    FormAction(a.getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> a.sheets.dismiss() },
                ),
            ),
            onDismiss = { a.sheets.dismiss() },
        )
    }
}

/** 落盘信息:真实落盘目录 + 当前会话附件汇总。 */
internal fun showProtoStorageSheet(a: SpaceActivity) {
    a.sheets.show {
        var entries by remember { mutableStateOf<List<String>>(emptyList()) }
        var loading by remember { mutableStateOf(true) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            val messages = try {
                withContext(Dispatchers.IO) { a.fetchAllFilesPaged() }
            } catch (_: Exception) {
                emptyList()
            }
            entries = collectSpaceFileEntries(messages).map { "${it.attachment.name} · ${formatFileSize(it.attachment.size)}" }
            loading = false
        }
        SpaceBottomSheet(a.getString(R.string.space_storage_title), a.convTitleText, { a.sheets.dismiss() }) {
            SpaceSheetSection(a.getString(R.string.space_storage_dir)) {
                Text(
                    a.dropDir.ifBlank { "Chat/my_device" },
                    style = LinNasType.bodySmall.copy(color = LocalLinNasColors.current.primary),
                )
            }
            SpaceSheetSection(a.getString(R.string.space_storage_recent, entries.size)) {
                when {
                    loading -> Text(a.getString(R.string.space_files_loading), style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim))
                    entries.isEmpty() -> Text(a.getString(R.string.space_storage_empty), style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim))
                    else -> entries.take(30).forEach {
                        Text(it, style = LinNasType.overline.copy(color = LocalLinNasColors.current.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** 成员与在线设备:真实 peers + 会话成员快照(头像、平台图标与 Web 对齐)。 */
internal fun showProtoMembersSheet(a: SpaceActivity) {
    a.sheets.show {
        SpaceBottomSheet(a.getString(R.string.space_members_title), a.convTitleText, { a.sheets.dismiss() }) {
            val conv = a.conversations.firstOrNull { it.id == a.activeConv }
            val members = buildMemberRows(a, conv)
            val devices = buildDeviceRows(a)
            val lin = LocalLinNasColors.current
            if (members.isEmpty() && devices.isEmpty()) {
                Text(a.getString(R.string.space_members_empty), style = LinNasType.overline.copy(color = lin.textDim))
            }
            if (members.isNotEmpty()) {
                SpaceSheetSection(a.getString(R.string.space_members_section)) {
                    members.forEach { r -> MemberSheetRowView(a, r, isDevice = false) }
                }
            }
            if (devices.isNotEmpty()) {
                SpaceSheetSection(a.getString(R.string.space_devices_section)) {
                    devices.forEach { r -> MemberSheetRowView(a, r, isDevice = true) }
                }
            }
        }
    }
}

private data class MemberSheetRow(
    val name: String,
    val sub: String,
    val status: String,
    val online: Boolean,
    val avatarUrl: String,
    val platform: String = "",
)

@Composable
private fun MemberSheetRowView(a: SpaceActivity, r: MemberSheetRow, isDevice: Boolean) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isDevice) {
            val phone = spaceDeviceIsPhone(r.platform, r.name)
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (phone) R.drawable.ic_device_phone else R.drawable.ic_device_desktop),
                    contentDescription = null,
                    tint = lin.primary,
                    modifier = Modifier.size(15.dp),
                )
            }
        } else {
            SpaceAvatar(r.name, mine = false, avatarUrl = r.avatarUrl)
        }
        Column(Modifier.weight(1f)) {
            Text(r.name, style = LinNasType.bodySmall.copy(color = lin.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.sub.isNotBlank()) {
                Text(r.sub, style = LinNasType.overline.copy(color = lin.textDim), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            r.status,
            style = LinNasType.overline.copy(color = if (r.online) lin.success else lin.textDim),
            maxLines = 1,
        )
    }
}

private fun spaceDeviceIsPhone(platform: String, name: String): Boolean {
    val p = platform.lowercase()
    val n = name.lowercase()
    return p.contains("android") || p.contains("ios") || p.contains("iphone") || p.contains("ipad") ||
        n.contains("android") || n.contains("iphone") || n.contains("ipad")
}

private fun buildMemberRows(a: SpaceActivity, conv: SpaceConversation?): List<MemberSheetRow> {
    if (conv == null) return emptyList()
    val online = a.getString(R.string.space_members_online)
    val offline = a.getString(R.string.space_members_offline)
    return conv.members.map { member ->
        val parsed = parseDeviceMember(member.key)
        val peer = a.peers.firstOrNull { it.key == member.key || it.key == parsed?.first || it.name == member.name }
        val device = peer?.devices?.firstOrNull { it.id == parsed?.second }
        val isOnline = when {
            peer == null -> false
            parsed != null -> device?.online == true
            else -> peer.devices.any { it.online }
        }
        MemberSheetRow(
            name = member.name.ifBlank { member.key },
            sub = peer?.name.orEmpty(),
            status = if (isOnline) online else offline,
            online = isOnline,
            avatarUrl = peer?.avatarUrl.orEmpty(),
        )
    }
}

/** 在线互通设备:同一台物理设备可能登记在多个账号下(同名同平台),按名称 + 平台合并展示。 */
private fun buildDeviceRows(a: SpaceActivity): List<MemberSheetRow> {
    val online = a.getString(R.string.space_members_online)
    val offline = a.getString(R.string.space_members_offline)
    val byKey = LinkedHashMap<String, MemberSheetRow>()
    val owners = HashMap<String, LinkedHashSet<String>>()
    a.peers.forEach { peer ->
        peer.devices.forEach { d ->
            val name = d.name.ifBlank { d.id }
            val phone = spaceDeviceIsPhone(d.platform, name)
            val key = name.lowercase() + "|" + (if (phone) "phone" else "pc")
            val prev = byKey[key]
            val mergedOnline = (prev?.online ?: false) || d.online
            byKey[key] = MemberSheetRow(
                name = name,
                sub = prev?.sub ?: d.platform.ifBlank { d.id },
                status = if (mergedOnline) online else offline,
                online = mergedOnline,
                avatarUrl = "",
                platform = prev?.platform ?: d.platform,
            )
            if (peer.name.isNotBlank()) {
                owners.getOrPut(key) { LinkedHashSet() }.add(peer.name)
            }
        }
    }
    return byKey.map { (key, row) ->
        val own = owners[key].orEmpty().joinToString(" · ")
        row.copy(sub = listOf(row.platform, own).filter { it.isNotBlank() }.joinToString(" · "))
    }
}

/** 收藏与归档合并面板,点击收藏可定位到原消息。 */
internal fun showProtoStarsArchivesSheet(a: SpaceActivity) {
    a.sheets.show {
        SpaceBottomSheet(a.getString(R.string.space_stars_archives_title), a.convTitleText, { a.sheets.dismiss() }) {
            SpaceSheetSection(a.getString(R.string.space_tab_stars) + " (${a.starredMessages.size})") {
                if (a.starredMessages.isEmpty()) {
                    Text(a.getString(R.string.space_home_stars_empty), style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim))
                } else {
                    a.starredMessages.take(20).forEach { m ->
                        Text(
                            a.summaryOf(m).take(50),
                            style = LinNasType.bodySmall.copy(color = LocalLinNasColors.current.text),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { a.sheets.dismiss(); a.locateMessage(m) },
                        )
                    }
                }
            }
            SpaceSheetSection(a.getString(R.string.space_tab_archives) + " (${a.archives.size})") {
                if (a.archives.isEmpty()) {
                    Text(a.getString(R.string.space_home_archive_empty), style = LinNasType.overline.copy(color = LocalLinNasColors.current.textDim))
                } else {
                    a.archives.forEach { arc ->
                        Text(
                            arc.title,
                            style = LinNasType.bodySmall.copy(color = LocalLinNasColors.current.text),
                            modifier = Modifier.clickable { openProtoArchiveViewer(a, arc) },
                        )
                    }
                }
            }
        }
    }
}

/** 阅后即焚:点击气泡即服务端软删除,并给出本地提示。 */
internal fun SpaceActivity.destroyBurnMessage(m: SpaceMessage) {
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceSoftDelete(activeConv, m.seq) }
            messages = messages.filterNot { it.seq == m.seq }
            burnSeqs.remove(m.seq)
            refreshStarred()
            refreshConversationsQuiet()
            toast(getString(R.string.space_burn_destroyed))
        } catch (e: Exception) {
            toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/** 链接用系统浏览器打开;失败时给出提示,不把 token 拼进 URL。 */
internal fun openSpaceUrl(url: String) {
    val ctx = LinNasProApp.instance ?: return
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Snack.show(ctx.getString(R.string.space_no_browser))
    }
}
