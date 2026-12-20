package com.linnaspro.app.ui.space

import com.linnaspro.app.SpaceMessage

/*
 * Android 对话空间原型对齐用的纯逻辑。
 *
 * 不依赖 Android / Compose,便于 JVM 单测;UI 只消费这里的状态枚举与判定结果。
 */

/** 原型中的两个视图:会话首页 / 聊天页。 */
enum class SpaceScreenRoute { HOME, CHAT }

/** 首页三个 Tab。 */
enum class SpaceHomeTab { SESSIONS, STARS, ARCHIVES }

/** 搜索筛选,顺序与原型 chips 一致。 */
enum class SpaceSearchFilter { ALL, TEXT, IMAGE, LINK, STARRED }

/**
 * 归档消息快照。归档是本机能力(与 Web 端一致),保存发送者/设备/正文/引用快照,
 * 因此即使原消息翻出加载页,归档查看器仍能看到当时的内容。
 */
data class SpaceArchiveItem(
    val seq: Long,
    val sender: String,
    val device: String,
    val time: String,
    val text: String,
    val quote: String = "",
)

data class SpaceArchive(
    val id: String,
    val title: String,
    val targetConv: String,
    val created: Long,
    val items: List<SpaceArchiveItem>,
)

private val sensitivePattern = Regex(
    "(password|passwd|\u5bc6\u7801|token|sk-[a-zA-Z0-9]{8,}|\u8eab\u4efd\u8bc1|\u94f6\u884c\u5361|\\b\\d{16,19}\\b)",
    RegexOption.IGNORE_CASE,
)

/** 输入区敏感凭据提示,口径与原型一致。只做提醒,不阻断发送。 */
fun isSensitiveDraft(text: String): Boolean = sensitivePattern.containsMatchIn(text)

private val urlPattern = Regex(
    "https?://[^\\s\u4e00-\u9fff\uff0c\u3002\uff1b\u3001\uff09)\"']+",
    RegexOption.IGNORE_CASE,
)

/** 提取正文里第一个链接;去掉常见中文标点尾巴,避免把句号带进链接。 */
fun spaceFirstUrl(text: String): String? =
    urlPattern.find(text)?.value?.trimEnd('\u3002', '\uff0c', '\uff1b', '\u3001', '\uff09', ')', '\u0022', '\'')

/**
 * 搜索筛选。正文命中覆盖文本、引用快照、附件名、设备与平台;
 * 链接 / 图片 / 文本筛选按原型语义互斥地看消息形态。
 */
fun spaceSearchMatch(
    message: SpaceMessage,
    query: String,
    filter: SpaceSearchFilter,
): Boolean {
    if (filter == SpaceSearchFilter.STARRED && !message.starred) return false
    if (filter == SpaceSearchFilter.IMAGE && message.attachments.isEmpty()) return false
    val firstUrl = spaceFirstUrl(message.text) ?: spaceFirstUrl(message.replyText)
    if (filter == SpaceSearchFilter.LINK && firstUrl == null) return false
    if (filter == SpaceSearchFilter.TEXT && (message.text.isBlank() || firstUrl != null)) return false

    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return true
    val hay = buildList {
        add(message.text)
        add(message.replyText)
        add(message.deviceName)
        add(message.platform)
        message.attachments.forEach { add(it.name) }
    }.joinToString(" ").lowercase()
    return hay.contains(needle)
}

private val mentionPattern = Regex("(^|\\s)@([^\\s@]*)$")

/** 正在输入的 @ 查询串;null 表示当前不在提及输入态。 */
fun spaceMentionQuery(text: String): String? =
    mentionPattern.find(text)?.groupValues?.getOrNull(2)

/** @ 候选:所有人 + 当前会话成员 + 账号名,去重后最多 8 条。 */
fun spaceMentionCandidates(
    query: String,
    memberNames: Collection<String>,
    peerNames: Collection<String>,
): List<String> {
    val all = buildList {
        add("\u6240\u6709\u4eba")
        addAll(memberNames.map { it.trim() })
        addAll(peerNames.map { it.trim() })
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val q = query.trim()
    return if (q.isEmpty()) all.take(8) else all.filter { it.contains(q, true) }.take(8)
}

/** 把候选名替换进草稿末尾的 @xxx。 */
fun spaceApplyMention(text: String, name: String): String {
    val m = mentionPattern.find(text) ?: return text + if (text.endsWith(" ")) "@$name " else " @$name "
    val start = m.range.first + m.groupValues[1].length
    return text.substring(0, start) + "@$name " + text.substring(m.range.last + 1)
}

/**
 * 引用树:向上追溯父引用,再向下收集所有回复,去重后按 seq 升序,
 * 供「引用树」面板直接展示真实会话关系。
 */
fun spaceThreadMessages(messages: List<SpaceMessage>, seq: Long): List<SpaceMessage> {
    if (seq <= 0) return emptyList()
    val bySeq = messages.associateBy { it.seq }
    val target = bySeq[seq] ?: return emptyList()
    val out = LinkedHashMap<Long, SpaceMessage>()
    out[target.seq] = target

    var cursor = target
    val seenUp = HashSet<Long>(listOf(seq))
    while (cursor.replyTo > 0) {
        val parent = bySeq[cursor.replyTo] ?: break
        if (!seenUp.add(parent.seq)) break
        out[parent.seq] = parent
        cursor = parent
    }

    var added = true
    val childrenGuard = HashSet<Long>(out.keys)
    while (added) {
        added = false
        messages.forEach { m ->
            if (m.replyTo > 0 && childrenGuard.contains(m.replyTo) && childrenGuard.add(m.seq)) {
                out[m.seq] = m
                added = true
            }
        }
    }
    return out.values.sortedBy { it.seq }
}

/** 引用树节点(与 Web spaceTree.ts 口径一致:孤儿视为根,环自动断开)。 */
data class SpaceQuoteNode(
    val seq: Long,
    val message: SpaceMessage,
    val children: List<SpaceQuoteNode>,
    val depth: Int,
)

/** 用当前会话消息构建引用森林:顶层与子节点均按创建时间升序;首尾成环时取最早一条作根。 */
fun buildSpaceQuoteForest(messages: List<SpaceMessage>): List<SpaceQuoteNode> {
    val bySeq = messages.filter { it.seq > 0 }.associateBy { it.seq }
    if (bySeq.isEmpty()) return emptyList()
    val childrenOf = HashMap<Long, MutableList<Long>>()
    val roots = ArrayList<Long>()
    for (m in messages) {
        if (m.seq <= 0) continue
        val parent = m.replyTo.takeIf { it > 0 && it != m.seq && bySeq.containsKey(it) }
        if (parent != null) {
            childrenOf.getOrPut(parent) { ArrayList() }.add(m.seq)
        } else if (!roots.contains(m.seq)) {
            roots.add(m.seq)
        }
    }
    fun build(seq: Long, depth: Int, seen: Set<Long>): SpaceQuoteNode? {
        val msg = bySeq[seq] ?: return null
        val nextSeen = seen + seq
        val kids = (childrenOf[seq] ?: emptyList())
            .filter { it !in nextSeen }
            .sortedBy { bySeq[it]?.created ?: 0L }
            .mapNotNull { build(it, depth + 1, nextSeen) }
        return SpaceQuoteNode(seq, msg, kids, depth)
    }
    if (roots.isEmpty()) {
        val earliest = messages.filter { it.seq > 0 }.minByOrNull { it.created }?.seq ?: return emptyList()
        roots.add(earliest)
        val parent = bySeq[earliest]?.replyTo ?: 0L
        if (parent > 0) childrenOf[parent]?.remove(earliest)
    }
    return roots.distinct().sortedBy { bySeq[it]?.created ?: 0L }.mapNotNull { build(it, 0, emptySet()) }
}

/** 某条消息的祖先 seq 集合(用于在引用树里高亮当前链)。 */
fun spaceQuoteAncestors(messages: List<SpaceMessage>, seq: Long): Set<Long> {
    val bySeq = messages.associateBy { it.seq }
    val out = LinkedHashSet<Long>()
    var cur = bySeq[seq]
    while (cur != null && cur.replyTo > 0 && out.add(cur.replyTo)) {
        cur = bySeq[cur.replyTo]
    }
    return out
}

/** 会话卡片时间:服务端给 ISO8601,列表只显示 HH:mm 或 MM-dd。 */
fun spaceConvTimeLabel(updated: String): String {
    if (updated.isBlank()) return ""
    return runCatching {
        when {
            updated.length >= 16 && updated[10] == 'T' -> updated.substring(11, 16)
            updated.length >= 10 -> updated.substring(5, 10)
            else -> updated.take(5)
        }
    }.getOrDefault(updated.take(5))
}

/** 会话里当前在线设备数量:自会话看本账号设备,其它会话看成员 key 对应的设备/账号。 */
fun conversationOnlineCount(conv: SpaceConversation, peers: List<SpacePeer>): Int {
    if (conv.isSelf) {
        return peers.filter { it.self }.sumOf { peer -> peer.devices.count { it.online } }
    }
    val memberKeys = conv.members.map { it.key }.toSet()
    val deviceIds = memberKeys.mapNotNull { parseDeviceMember(it)?.second }.toSet()
    val accountKeys = memberKeys.mapNotNull { parseDeviceMember(it)?.first }
    return peers.sumOf { peer ->
        val accountMatch = memberKeys.contains(peer.key) || accountKeys.contains(peer.key)
        if (accountMatch && peer.devices.any { it.online }) 1
        else peer.devices.count { deviceIds.contains(it.id) && it.online }
    }
}
