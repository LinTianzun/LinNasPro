package com.linnaspro.app.ui.space

/*
 * 对话空间的「会话」纯逻辑:数据模型 + 排序 / 未读汇总 / 标题 / 新建校验。
 *
 * 这里刻意不依赖任何 Android 或 Compose 类型,方便在 JVM 单测里直接验证
 * (见 app/src/test/java/com/linnaspro/app/space/SpaceConvLogicTest.kt)。
 */

/** 对端账号下的一台设备(来自 GET /api/space/peers 的 devices)。 */
data class SpacePeerDevice(
    val id: String,
    val name: String,
    val platform: String,
    val lastSeen: String,
    /** 服务端 /api/space/peers 返回的实时在线标记。 */
    val online: Boolean = false,
)

/** 一个可与本账号对话的账号;devices 是其已注册的终端。 */
data class SpacePeer(
    val key: String,
    val name: String,
    val self: Boolean,
    val devices: List<SpacePeerDevice> = emptyList(),
    /** 账号头像直链(带令牌的绝对地址);未设置头像为空串。 */
    val avatarUrl: String = "",
)

/** 会话成员快照;isMe 标记「就是当前登录账号」。 */
data class SpaceConversationMember(
    val key: String,
    val name: String,
    val isMe: Boolean,
)

/** 会话最后一条消息的摘要(服务端裁剪过,只保留下单条所需字段)。 */
data class SpaceConversationLast(
    val seq: Long,
    val text: String,
    val kind: String,
    val created: Long,
    val sender: String,
)

/**
 * 一个对话(会话)。
 *
 * - kind: self / direct / group
 * - id: 自会话 `self:<owner>`、单聊 `direct:<a>|<b>`、群聊 `group:<random>`
 * - owner: 仅群聊有意义,标记当前账号是否为群主(可删除)
 */
data class SpaceConversation(
    val id: String,
    val kind: String,
    val title: String,
    val members: List<SpaceConversationMember> = emptyList(),
    val last: SpaceConversationLast? = null,
    val unread: Int = 0,
    val updated: String = "",
    val owner: Boolean = false,
    /** 会话置顶标记(服务端按账号+设备持久化)。 */
    val pinned: Boolean = false,
) {
    val isSelf: Boolean get() = kind == SELF
    val isGroup: Boolean get() = kind == GROUP

    companion object {
        const val SELF = "self"
        const val DIRECT = "direct"
        const val GROUP = "group"
    }
}

/** 新建会话的两种类型;wire 为提交给服务端的 kind 值。 */
enum class NewConvKind(val wire: String) {
    Direct(SpaceConversation.DIRECT),
    Group(SpaceConversation.GROUP),
}

/** 新建会话的选择校验错误;由 UI 翻译成文案。 */
enum class NewConvError {
    NeedExactlyOne,
    NeedAtLeastTwo,
}

/**
 * 会话列表排序:自会话固定在最前,其余按最后更新时间倒序(字符串比较,ISO8601 可直接比)。
 * 时间相同或无时间时保持原相对顺序(稳定)。
 */
fun sortConversations(items: List<SpaceConversation>): List<SpaceConversation> {
    return items.sortedWith(
        Comparator { a, b ->
            val sa = if (a.isSelf) 0 else 1
            val sb = if (b.isSelf) 0 else 1
            if (sa != sb) {
                sa - sb
            } else {
                // 空 updated 视为最旧(倒序时排最后)。
                when {
                    a.updated.isEmpty() && b.updated.isEmpty() -> 0
                    a.updated.isEmpty() -> 1
                    b.updated.isEmpty() -> -1
                    else -> b.updated.compareTo(a.updated)
                }
            }
        },
    )
}

/**
 * 进入对话空间时默认打开的会话：取最近活跃（updated 最大）的一条，
 * 而不是固定 self。updated 相同则按最后消息时间兜底，再相同保持第一项。
 */
fun pickDefaultConv(items: List<SpaceConversation>): SpaceConversation? {
    if (items.isEmpty()) return null
    var best = items[0]
    for (c in items.drop(1)) {
        val newer = c.updated > best.updated ||
            (c.updated == best.updated && (c.last?.created ?: 0L) > (best.last?.created ?: 0L))
        if (newer) best = c
    }
    return best
}

/** 所有会话未读之和(用于入口角标)。 */
fun conversationUnreadTotal(items: List<SpaceConversation>): Int =
    items.sumOf { it.unread.coerceAtLeast(0) }

/** 单个会话未读角标文案:0 不显示,>99 显示 99+。 */
fun unreadBadge(unread: Int): String = when {
    unread <= 0 -> ""
    unread > 99 -> "99+"
    else -> unread.toString()
}

/** 非本账号的成员名列表(用于单聊/群聊的默认标题)。 */
fun otherMemberNames(members: List<SpaceConversationMember>): List<String> =
    members.filterNot { it.isMe }.map { it.name.ifBlank { it.key } }

/**
 * 会话展示标题:
 * 1. 服务端给了标题优先用;
 * 2. 自会话回落「我的设备」;
 * 3. 单聊用对端名字;
 * 4. 群聊把其余成员名用顿号拼起来。
 */
fun conversationTitle(conv: SpaceConversation, selfLabel: String): String {
    if (conv.title.isNotBlank()) return conv.title
    if (conv.isSelf) return selfLabel
    val others = otherMemberNames(conv.members)
    return when {
        others.isEmpty() -> selfLabel
        else -> others.joinToString("、")
    }
}

/** 会话副标题:最后一条消息的正文摘要(空则空串)。 */
fun conversationSubtitle(conv: SpaceConversation): String = conv.last?.text.orEmpty()

/** 新建会话校验:单聊恰好 1 个、群聊至少 2 个(均指「除自己之外的账号」)。 */
fun validateNewConversation(kind: NewConvKind, memberCount: Int): NewConvError? = when (kind) {
    NewConvKind.Direct -> if (memberCount != 1) NewConvError.NeedExactlyOne else null
    NewConvKind.Group -> if (memberCount < 2) NewConvError.NeedAtLeastTwo else null
}

/** 规整新建会话的成员:去空、去重、保持首次出现顺序。 */
fun newConversationMembers(selected: Collection<String>): List<String> {
    val out = LinkedHashSet<String>()
    selected.forEach { if (it.isNotBlank()) out.add(it.trim()) }
    return out.toList()
}

/** 设备名拼接(账号行的副标题)。 */
fun peerDeviceSummary(peer: SpacePeer): String =
    peer.devices.map { it.name.ifBlank { it.platform } }.filter { it.isNotBlank() }.joinToString(" · ")

/**
 * 会话筛选（纯前端，与 Web filterConversations 对齐）：按标题 / 最近消息摘要 / 成员名匹配，
 * 大小写不敏感；空白关键词返回原列表（保持引用）。
 */
fun filterConversations(
    items: List<SpaceConversation>,
    query: String,
    selfLabel: String,
): List<SpaceConversation> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return items
    return items.filter { c ->
        val hay = buildString {
            append(conversationTitle(c, selfLabel)).append(' ')
            append(conversationSubtitle(c)).append(' ')
            c.members.forEach { append(it.name).append(' ') }
        }.lowercase()
        hay.contains(q)
    }
}

/** 一个会话分组：kind 取 self / direct / group，组内按最近更新时间倒序。 */
data class ConversationGroup(val kind: String, val items: List<SpaceConversation>)

/**
 * 按「我的设备 / 单聊 / 群聊」分组，组内按最近更新时间倒序（updated 降序，时间相同再看最后消息时间），
 * 空组不返回，顺序固定 self → direct → group（与 Web groupConversations 一致）。
 */
fun groupConversations(items: List<SpaceConversation>): List<ConversationGroup> {
    val byRecent = Comparator<SpaceConversation> { a, b ->
        when {
            a.updated == b.updated -> {
                val ca = a.last?.created ?: 0L
                val cb = b.last?.created ?: 0L
                cb.compareTo(ca)
            }
            a.updated.isEmpty() -> 1
            b.updated.isEmpty() -> -1
            else -> b.updated.compareTo(a.updated)
        }
    }
    return listOf(SpaceConversation.SELF, SpaceConversation.DIRECT, SpaceConversation.GROUP).mapNotNull { kind ->
        val part = items.filter { it.kind == kind }.sortedWith(byRecent)
        if (part.isEmpty()) null else ConversationGroup(kind, part)
    }
}
