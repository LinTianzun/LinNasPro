package com.linnaspro.app

import java.security.MessageDigest

// ---------- 数据模型 ----------

// ---------- 缓存作用域(N-A-3) ----------

/**
 * 从 baseUrl + sessionUser 派生稳定缓存作用域键。
 *
 * N-A-3:本地缓存(离线文件 / 播放进度 / 收藏 / 最近)若只按 vpath 缓存,切换服务器或
 * 多用户服务器切换账号后会用错缓存,造成跨服务器 / 跨用户数据泄漏。
 * 这里用服务器地址 + 用户名派生一个稳定短哈希作为作用域前缀,让不同作用域的缓存互不碰撞。
 *
 * @return baseUrl 为空(未登录 / 单机本地)返回 "local";否则返回 SHA-256 前 16 位十六进制。
 */
fun scopeKeyOf(baseUrl: String, sessionUser: String): String {
    val server = baseUrl.trim().trimEnd('/')
    if (server.isEmpty()) return "local"
    val raw = "server:$server|user:$sessionUser"
    val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
    val hex = StringBuilder(32)
    for (b in digest) hex.append("%02x".format(b))
    return hex.substring(0, 16)
}

/** 作用域键 + 用户 vpath → 存储层使用的带作用域 vpath(用于 Room 主键 / 缓存键)。 */
fun scopedVpathOf(scope: String, vpath: String): String = "$scope|$vpath"

/** 带作用域 vpath → 还原用户 vpath(作用域前缀后第一个 '|' 之后的部分)。 */
fun unscopedVpathOf(scoped: String): String = scoped.substringAfter('|')

/** 当前作用域下的用户 vpath(Offline / Playback Store 存储键)。 */
fun scopedVpath(vpath: String): String = scopedVpathOf(ServerConfig.scopeKey(), vpath)

data class Library(
    val id: String,
    val name: String,
    val path: String,
    val readOnly: Boolean = false,
    val enabled: Boolean = true,
    /** 「不在媒体库展示」的相对路径(相对库根、正斜杠);为空表示未隐藏任何条目。 */
    val mediaHide: List<String> = emptyList(),
)

// ---------- 合集(Collection):按账号保存的媒体收藏集 ----------

/** 合集里的一条:可以是文件或目录(vpath)。 */
data class CollectionEntry(
    val vpath: String,
    val name: String,
    val isDir: Boolean,
    val addedAt: Long,
)

/** 一个合集(服务端 /api/collections)。 */
data class Collection(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val entries: List<CollectionEntry>,
    /** 合集封面:存储库内图片 vpath;空串表示无封面。旧服务端缺此字段时默认空。 */
    val cover: String = "",
)

data class Entry(
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modTime: Long,
    /** 完整虚拟路径(媒体库/搜索结果为绝对 vpath;目录列表为空,由 basePath+name 拼)。 */
    val vpath: String? = null,
)

data class LsResp(
    val lib: Library,
    val path: String,
    val entries: List<Entry>,
    val exists: Boolean,
)

data class UploadInitResp(
    val uploadId: String,
    val received: Long,
    val chunkSize: Long,
)

data class UploadChunkResp(val received: Long)

data class UploadCompleteResp(
    val vpath: String,
    val name: String,
)

/** 已连接设备(/api/devices)。id 为服务端持久化标识,别名/禁止状态按它保存。 */
data class Device(
    val id: String,
    val ip: String,
    val ua: String,
    val name: String,
    val alias: String,
    val blocked: Boolean,
    val online: Boolean,
    val first: Long,
    val last: Long,
    val count: Long,
)

/** 最近播放/继续观看条目(/api/playback/recent),position/duration 单位为秒。 */
data class PlaybackRecent(
    val vpath: String,
    val position: Double,
    val duration: Double,
    val updated: Long,
)

/** 内容搜索命中(/api/search/content):同一文件的片段已聚合。 */
data class ContentHit(
    val vpath: String,
    val name: String,
    val size: Long,
    val snippets: List<String>,
)

/** 保险箱条目(/api/vault/ls)。 */
data class VaultEntry(
    val name: String,
    val size: Long,
    val modTime: Long,
    val isDir: Boolean,
    val path: String = "",
    /** 多根协议:条目所属存储库 id(主根为空)。 */
    val lib: String = "",
    /** 多根协议:条目所属存储库名(根层小标签用,主根为空)。 */
    val libName: String = "",
)

/**
 * 保险箱根层「存储库总览」的一张卡(/api/vault/roots)。
 *
 * `id == ""` 表示主根(默认保险箱);其余每项对应一个存储库的保险箱根 `lib:<libId>`。
 * 服务端字段全部按容错处理:缺失即为 0 / false 之外的默认值。
 */
data class VaultRoot(
    val id: String = "",
    val name: String = "",
    val libId: String = "",
    val libName: String = "",
    val usedBytes: Long = 0,
    val totalBytes: Long = 0,
    val freeBytes: Long = 0,
    val files: Int = 0,
    val available: Boolean = true,
) {
    /** 主根(默认保险箱):id 为空。 */
    val isMain: Boolean get() = id.isBlank()

    /**
     * 进入该根保险箱的逻辑路径:主根(默认保险箱)必须是空串——服务端在 rel=="" 时
     * 会把所有库的保险箱汇总成一层(汇总根层);只有存储库根才是 `lib:<libId>`。
     *
     * 特别注意:主根物理上可能落在某个存储库里(旧版默认落点),此时服务端会下发
     * libId=该库 id、libName=该库名(仅用于前端展示卷容量归属),但主根的入口语义仍然
     * 是「汇总根层」。若按 libId 拼成 `lib:<id>`,进入的其实是那个库而不是主根;而那个库的
     * 保险箱目录可能尚未建立 → 服务端 errBadPath → 400「路径无效」/ 读取失败。
     */
    val entryPath: String get() = if (isMain) "" else "lib:$libId"

    /** 已用占比 0..1(总量未知时按 0)。 */
    fun usedFraction(): Float =
        if (totalBytes > 0) (usedBytes.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat() else 0f
}

/**
 * 总览里实际显示的卡片:主根仅当其中确有内容(有文件或已占用字节)时出现;
 * 存储库根始终显示。避免一个空的「默认保险箱」永久占位。
 */
internal fun visibleVaultRoots(roots: List<VaultRoot>): List<VaultRoot> =
    roots.filter { !it.isMain || it.files > 0 || it.usedBytes > 0 }

/** 磁盘/存储库剩余空间(/api/disks)。 */
data class DiskInfo(
    val id: String,
    val name: String,
    val path: String,
    val freeMB: Long,
    val totalMB: Long,
)

// ---------- 对话空间:同一账号的 Web 与 Android 之间的私人收件箱 ----------

/** 对话附件(/api/space/messages 的 attachments 项)。 */
data class SpaceAttachment(
    val id: String,
    val name: String,
    val size: Long,
    val mime: String,
    val created: Long,
    val url: String = "",
    /** 非图片附件的缩略图地址(签名,TTL 与 [url] 一致);图片/无缩略图时为空。 */
    val thumbUrl: String = "",
)

/** 一条对话消息。seq 为服务端自增游标。 */
data class SpaceMessage(
    val seq: Long,
    val kind: String,
    val text: String,
    val sender: String,
    val clientId: String,
    /** 发送端稳定标识与可读名称,用于区分本机/对端。 */
    val deviceId: String = "",
    val deviceName: String = "",
    val platform: String = "",
    val created: Long,
    val attachments: List<SpaceAttachment> = emptyList(),
    /** 引用回复的目标 seq(0 表示非回复);replySender/replyText 为发送时服务端快照。 */
    val replyTo: Long = 0,
    val replySender: String = "",
    val replyText: String = "",
    /** 交互态(持久化在服务端 space.db):收藏 / 置顶 / 撤回 / 表情回应。 */
    val starred: Boolean = false,
    val pinned: Boolean = false,
    val recalled: Boolean = false,
    val reactions: List<SpaceReaction> = emptyList(),
)

/** 一条表情回应:emoji + 回应过的设备 ID(按设备去重,含本机即 mine)。 */
data class SpaceReaction(
    val emoji: String,
    val devices: List<String> = emptyList(),
)

/** GET /api/space/messages 的响应。latest 是当前账号的最大 seq。 */
data class SpaceListResp(
    val messages: List<SpaceMessage>,
    val latest: Long,
    /** 搜索关键词回显(仅带 q 查询时由服务端返回)。 */
    val query: String = "",
    /** 搜索命中条数(仅带 q 查询时由服务端返回)。 */
    val total: Long = 0,
)

/** GET /api/space/status:本机未读 + 当前账号容量。 */
data class SpaceStatus(
    val latest: Long,
    val readSeq: Long,
    val unread: Long,
    val messageCount: Long,
    val attachmentBytes: Long,
    val quotaBytes: Long,
    val maxFileBytes: Long,
    val retentionDays: Int,
)

data class SpaceCleanupResp(
    val deletedMessages: Long,
    val deletedAttachments: Long,
    val freedBytes: Long,
    val status: SpaceStatus,
)

/** 未读入口角标;0 / 非法值隐藏,超过 99 显示 99+。 */
fun spaceUnreadBadge(unread: Long): String = when {
    unread <= 0 -> ""
    unread > 99 -> "99+"
    else -> unread.toString()
}

/** 引用摘要:合并空白并截断,空正文(纯附件)以 [附件] 代替,与服务端快照一致。 */
fun spaceReplySnippet(text: String, limit: Int = 60): String {
    val clean = text.trim().replace(Regex("\\s+"), " ")
    if (clean.isEmpty()) return "[附件]"
    if (clean.length <= limit) return clean
    return clean.take(limit.coerceAtLeast(1) - 1) + "…"
}

/** 多选复制:按消息顺序拼接非空文本,消息之间空一行。 */
fun spaceJoinCopiedText(parts: List<String>): String =
    parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")

/** 搜索命中摘要:围绕首个命中位置截取上下文,两端超长时补省略号。 */
fun spaceSearchSnippet(text: String, query: String, limit: Int = 60): String {
    val clean = text.trim().replace(Regex("\\s+"), " ")
    if (clean.isEmpty()) return "[附件]"
    val max = limit.coerceAtLeast(1)
    if (clean.length <= max) return clean
    val idx = clean.indexOf(query, ignoreCase = true)
    if (idx < 0) return clean.take(max - 1) + "…"
    val start = (idx - max / 3).coerceIn(0, (clean.length - max).coerceAtLeast(0))
    val end = (start + max).coerceAtMost(clean.length)
    return buildString {
        if (start > 0) append('…')
        append(clean, start, end)
        if (end < clean.length) append('…')
    }
}

/** 引用条发送者展示名:服务端快照优先,缺失时按原消息是否本机回退。 */
fun spaceReplySenderLabel(
    replySender: String,
    originalMine: Boolean?,
    fallback: String = "原消息",
): String = replySender.ifBlank { if (originalMine == true) "我" else fallback }

// ---------- M7 多用户 / 回收站 / 分享 ----------

/** 登录响应(/api/auth/login)。 */
data class LoginResp(
    val token: String,
    val username: String,
    val role: String,
    val idleLockMinutes: Int,
    val mustChangePassword: Boolean = false,
)

/** 当前会话(/api/auth/me)。 */
data class MeResp(
    val username: String,
    val role: String,
    val multiUser: Boolean,
    val idleLockMinutes: Int,
    val mustChangePassword: Boolean = false,
    val displayName: String = "",
    val avatarUrl: String = "",
    val avatarVersion: Int = 0,
)

/** 服务器端用户(/api/users)。 */
data class ServerUser(
    val id: String,
    val username: String,
    val role: String,
    val createdAt: Long,
    val disabled: Boolean,
    val displayName: String = "",
    val avatarUrl: String = "",
    val avatarVersion: Int = 0,
    val mustChangePassword: Boolean = false,
)

/** 个人中心资料(/api/auth/profile)。 */
data class ServerProfile(
    val id: String,
    val username: String,
    val displayName: String,
    val role: String,
    val avatarUrl: String,
    val avatarVersion: Int,
    val hasAvatar: Boolean,
    val mustChangePassword: Boolean,
)

/** 活跃会话(/api/auth/sessions);id 为 token 前 6 位。 */
data class SessionInfo(
    val id: String,
    val userId: Long,
    val username: String,
    val role: String,
    val ip: String,
    val created: Long,
    val lastSeen: Long,
    val current: Boolean,
)

/** 网络唤醒主机(/api/wol)。 */
data class WolHost(
    val id: String,
    val name: String,
    val mac: String,
)

/** 回收站条目(/api/trash)。 */
data class TrashItem(
    val id: String,
    val name: String,
    val origPath: String,
    val libId: String,
    val size: Long,
    val modTime: Long,
    val isDir: Boolean,
    val trashedAt: Long,
)

/** 分享链接(/api/shares)。 */
data class Share(
    val id: String,
    val vpath: String,
    val name: String,
    val isDir: Boolean,
    val createdBy: String,
    val createdAt: Long,
    val expiresAt: Long, // 0 = 永久
    val hasPassword: Boolean = false,
    val allowDownload: Boolean = false,
    /** 自定义分享码(/s/<code>)或默认 id;服务端下发 url 字段。 */
    val url: String = "",
    val oneTime: Boolean = false,
    val maxDownloads: Long = 0,
    val downloads: Long = 0,
    val remaining: Long = -1,
    val visits: Long = 0,
    val disabled: Boolean = false,
    val expired: Boolean = false,
    /** 分享页自定义品牌与封面(仅公开落地页展示)。 */
    val brandTitle: String = "",
    val brandTagline: String = "",
    val coverVPath: String = "",
) {
    /** 相对链接;兼容旧服务端没回 url 时按 id 兜底。 */
    val link: String get() = url.ifBlank { "/s/$id" }
    val hasBrand: Boolean get() = brandTitle.isNotBlank() || brandTagline.isNotBlank() || coverVPath.isNotBlank()
}

/** 分享某一天的访问 / 下载计数(/api/shares/access 的 daily)。 */
data class ShareDaily(
    val date: String,
    val visits: Long = 0,
    val downloads: Long = 0,
)

/** 分享统计接口返回(/api/shares/access):每日序列 + 明细条数 + 累计。 */
data class ShareAccess(
    val daily: List<ShareDaily> = emptyList(),
    val itemCount: Int = 0,
    val totalVisits: Long = 0,
    val totalDownloads: Long = 0,
)

/** 操作日志条目(/api/audit)。 */
data class AuditEntry(
    val time: Long,
    val user: String,
    val ip: String,
    val action: String,
    val method: String,
    val path: String,
    val target: String,
    val status: Int,
)

// ---------- P1 详情 / 字幕 ----------

/** 文件或目录详情(/api/info):目录给统计,媒体给 ffprobe 信息。 */
data class FileInfo(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modTime: Long,
    val kind: String,
    val ext: String,
    val files: Long,
    val dirs: Long,
    val totalBytes: Long,
    val width: Int,
    val height: Int,
    val duration: Double,
    val bitRate: Long,
    val videoCodec: String,
    val audioCodec: String,
    val fps: Double,
    // ---- 图片 EXIF(服务端 /api/info 在图片上填充;缺失为空/0) ----
    val shotTime: Long = 0L,
    val camera: String = "",
    val lens: String = "",
    val iso: Int = 0,
    val fNumber: String = "",
    val exposure: String = "",
    val focalLength: String = "",
)

/** 一条可用字幕轨(/api/subtitle)。 */
data class SubtitleTrack(
    val label: String,
    val lang: String,
    val name: String,
    val url: String,
)

/** 归档解压任务进度(/api/zip/extract/status);ZIP / TAR / TAR.GZ / TGZ / GZ 共用。 */
data class ArchiveJob(
    val id: String,
    /** running / done / error / canceled */
    val state: String,
    val done: Int,
    val total: Int,
    val error: String,
)

/** 归档内容预览条目(GET /api/zip/list 的 entries[]),与 Web ZipEntry 字段一致。 */
data class ArchiveEntry(
    /** 归档内完整路径;目录以 "/" 结尾 */
    val name: String,
    /** 当前目录下的显示名 */
    val rel: String,
    val isDir: Boolean,
    val size: Long,
    val modTime: Long = 0,
    val unsafe: Boolean = false,
    val symlink: Boolean = false,
    val encrypted: Boolean = false,
    val unsupported: Boolean = false,
) {
    companion object {
        fun parse(o: org.json.JSONObject): ArchiveEntry? {
            val name = o.optString("name")
            val rel = o.optString("rel").ifBlank {
                name.trimEnd('/').substringAfterLast('/')
            }
            if (name.isBlank() && rel.isBlank()) return null
            return ArchiveEntry(
                name = name.ifBlank { rel },
                rel = rel.ifBlank { name },
                isDir = o.optBoolean("isDir", false),
                size = o.optLong("size", 0L),
                modTime = o.optLong("modTime", 0L),
                unsafe = o.optBoolean("unsafe", false),
                symlink = o.optBoolean("symlink", false),
                encrypted = o.optBoolean("encrypted", false),
                unsupported = o.optBoolean("unsupported", false),
            )
        }
    }
}

/** 归档内容预览的一页(只读,不落盘);对应 GET /api/zip/list。 */
data class ArchiveListing(
    val name: String = "",
    val dir: String = "",
    val entries: List<ArchiveEntry> = emptyList(),
    /** 已扫描的归档条目总数 */
    val total: Int = 0,
    /** 归档内文件总数 */
    val files: Int = 0,
    /** 归档内文件未压缩大小合计 */
    val totalSize: Long = 0,
    /** 条目过多被截断时为 true */
    val truncated: Boolean = false,
) {
    companion object {
        fun parse(text: String): ArchiveListing = parse(org.json.JSONObject(text))

        fun parse(o: org.json.JSONObject): ArchiveListing {
            val arr = o.optJSONArray("entries")
            val entries = if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { ArchiveEntry.parse(it) }
            }
            return ArchiveListing(
                name = o.optString("name"),
                dir = o.optString("dir"),
                entries = entries,
                total = o.optInt("total", 0),
                files = o.optInt("files", 0),
                totalSize = o.optLong("totalSize", 0L),
                truncated = o.optBoolean("truncated", false),
            )
        }
    }
}

// ---------- 服务器配置(单服务器,M2 简化) ----------

object ServerConfig {
    var baseUrl: String
        get() = Prefs.get("base_url", "")
        set(v) = Prefs.set("base_url", v)

    var token: String
        get() = Prefs.get("token", "")
        set(v) = Prefs.set("token", v)

    // T-09:token / user / role 是三个独立的 Prefs 键。登录是「三连写」,
    // 若不加锁,另一线程(OkHttp 回调、通知、定时任务)可能读到
    // 「新 token + 旧角色」的撕裂态——角色判断出错就是权限问题。
    // 所有会话字段的读写都走 sessionLock,登录与清会话整体生效。
    private val sessionLock = Any()

    var sessionToken: String
        get() = synchronized(sessionLock) { Prefs.get("session_token", "") }
        set(v) { synchronized(sessionLock) { Prefs.set("session_token", v) } }

    /** 当前登录用户名(多用户模式)。 */
    var sessionUser: String
        get() = synchronized(sessionLock) { Prefs.get("session_user", "") }
        set(v) { synchronized(sessionLock) { Prefs.set("session_user", v) } }

    /**
     * 当前登录角色:admin / user / viewer。
     *
     * 评审安全 #20:**仅用于 UI 显隐,不是授权依据**。该值存在明文 SharedPreferences 里,
     * root / 调试包可改写它把管理员入口显示出来,但服务端仍按真实角色 403 拦截。
     */
    var sessionRole: String
        get() = synchronized(sessionLock) { Prefs.get("session_role", "") }
        set(v) { synchronized(sessionLock) { Prefs.set("session_role", v) } }

    /** 是否处于多用户模式(由 /api/auth/status 探测)。 */
    var multiUser: Boolean
        get() = Prefs.getBool("multi_user", false)
        set(v) = Prefs.setBool("multi_user", v)

    /**
     * 当前账号是否仍使用默认密码(服务端 mustChangePassword)。
     * 为 true 时服务端只放行查询会话 / 退出登录 / 改密,主界面必须先弹强制改密。
     *
     * 评审安全 #21:这是本地 flag,可被 root 篡改而绕开门禁页;真正的拦截点在服务端 403。
     */
    var mustChangePassword: Boolean
        get() = synchronized(sessionLock) { Prefs.getBool("must_change_password", false) }
        set(v) { synchronized(sessionLock) { Prefs.setBool("must_change_password", v) } }

    /** 原子写入整套会话(登录成功时调用):三个字段要么全旧要么全新。 */
    fun setSession(token: String, user: String, role: String) {
        synchronized(sessionLock) {
            Prefs.set("session_token", token)
            Prefs.set("session_user", user)
            Prefs.set("session_role", role)
        }
    }

    /** 清除本地会话(退出登录 / 会话失效时)。 */
    fun clearSession() {
        synchronized(sessionLock) {
            Prefs.clearSession()
            mustChangePassword = false
        }
    }

    /** baseUrl 去掉协议与结尾斜杠后的 host(:port),用于展示;地址为空返回 ""。 */
    fun host(): String = baseUrl.trim()
        .removePrefix("https://").removePrefix("http://").trimEnd('/')

    /**
     * 当前作用域键(N-A-3):由 baseUrl + sessionUser 派生,用于隔离本地缓存。
     *
     * 用 runCatching 兜底:单元测试里 Prefs 可能尚未 init,此时 baseUrl/sessionUser 读取会抛
     * UninitializedPropertyAccessException,统一按「本地」处理,避免测试崩溃。
     */
    fun scopeKey(): String {
        val server = runCatching { baseUrl }.getOrDefault("")
        val user = runCatching { sessionUser }.getOrDefault("")
        return scopeKeyOf(server, user)
    }

    /**
     * 界面展示用服务器名:优先服务端自定义显示名(如「客厅NAS」),再拼 host;
     * 没有自定义名时退化为 host;两者都空返回 ""。用于替代过去直接显示 IP。
     */
    fun displayLabel(): String {
        val name = Prefs.serverNameFor(baseUrl).trim()
        val h = host()
        return when {
            name.isNotBlank() && h.isNotBlank() -> "$name · $h"
            name.isNotBlank() -> name
            else -> h
        }
    }
}
