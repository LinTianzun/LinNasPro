package com.linnaspro.app.ui.space

import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.SpaceMessage

/*
 * 消息多选批量下载的纯逻辑:队列顺序 / 进度 / 成功失败汇总。
 *
 * 不依赖 Android,便于 JVM 单测;真正落盘与网络在 SpaceConversationFlows.kt 里。
 */

/** 一次批量下载的计划:按消息 seq 升序、附件原始顺序展开,按附件 id 去重,跳过空附件。 */
data class BulkPlan(val items: List<SpaceAttachment>) {
    val total: Int get() = items.size
    val isEmpty: Boolean get() = items.isEmpty()
}

/**
 * 生成批量下载队列。
 *
 * 顺序 = 选中消息按 seq 升序 → 每条消息里的附件按原顺序,保证下载顺序与界面阅读顺序一致;
 * 同一附件(相同 id)只下一次,避免重复。
 */
fun bulkPlan(messages: List<SpaceMessage>): BulkPlan {
    val seen = HashSet<String>()
    val out = ArrayList<SpaceAttachment>()
    messages.sortedBy { it.seq }.forEach { m ->
        m.attachments.forEach { a ->
            if (a.id.isBlank()) return@forEach
            if (seen.add(a.id)) out.add(a)
        }
    }
    return BulkPlan(out)
}

/** 批量下载累计结果。 */
data class BulkOutcome(val success: Int, val failed: Int) {
    val total: Int get() = success + failed
    val allSucceeded: Boolean get() = failed == 0
}

/** 记录一条下载结果(成功/失败)。失败不终止队列,由调用方继续下一条。 */
fun recordOutcome(outcome: BulkOutcome, success: Boolean): BulkOutcome =
    if (success) outcome.copy(success = outcome.success + 1)
    else outcome.copy(failed = outcome.failed + 1)

/** 逐条下载的进度快照。 */
data class BulkProgress(val done: Int, val total: Int) {
    /** 整体进度 0..1;total 为 0 时视为完成。 */
    val fraction: Float get() = if (total <= 0) 1f else (done.toFloat() / total).coerceIn(0f, 1f)
    /** 当前处理第几条(1 基),用于「正在下载 i/n」。 */
    val index: Int get() = (done + 1).coerceAtMost(total.coerceAtLeast(1))
}

fun bulkProgress(done: Int, total: Int): BulkProgress = BulkProgress(done.coerceAtLeast(0), total.coerceAtLeast(0))

fun nextBulkProgress(p: BulkProgress): BulkProgress = p.copy(done = (p.done + 1).coerceAtMost(p.total))

// ---- 新建会话 / 多选转发 / 批量删除 / 打包下载 的纯逻辑 ----

/**
 * 构造「同账号某台设备」的会话成员值:`dev:<accountKey>:<deviceId>`。
 *
 * 注意 accountKey 本身可能含冒号(如 `id:u1`),所以解析时必须从右侧最后一个冒号切分,
 * 见 [parseDeviceMember]。
 */
fun deviceMemberKey(accountKey: String, deviceId: String): String = "dev:$accountKey:$deviceId"

/** 解析设备成员值;不是 `dev:` 前缀或格式非法时返回 null。account 原样返回(可能含冒号)。 */
fun parseDeviceMember(member: String): Pair<String, String>? {
    if (!member.startsWith("dev:")) return null
    val rest = member.removePrefix("dev:")
    val i = rest.lastIndexOf(':')
    if (i <= 0 || i == rest.length - 1) return null
    return rest.substring(0, i) to rest.substring(i + 1)
}

/** 收集选中消息的 seq:按 seq 升序、去重,只保留仍存在的消息。 */
fun bulkSelectedSeqs(messages: List<SpaceMessage>, selected: Set<Long>): List<Long> =
    messages.asSequence()
        .filter { it.seq in selected }
        .map { it.seq }
        .distinct()
        .sorted()
        .toList()

/**
 * 批量下载 zip 的文件名:清理标签里的路径/非法字符,带条数与时间戳,避免重名覆盖。
 * [nowMillis] 显式传入便于单测得到稳定结果。
 */
fun bulkZipFileName(label: String, count: Int, nowMillis: Long): String {
    val safe = label.trim()
        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(40)
        .ifBlank { "space-attachments" }
    val ts = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
        .format(java.util.Date(nowMillis))
    return "LinNasPro-$safe-${count.coerceAtLeast(0)}-$ts.zip"
}

