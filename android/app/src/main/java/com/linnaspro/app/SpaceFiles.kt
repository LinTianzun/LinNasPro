package com.linnaspro.app

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 会话内「文件」聚合视图：把同一会话所有附件按 图片/视频/文档/其他 分组列出，
 * 支持预览、下载、保存到存储库。数据来自既有分页消息接口（向前翻页取全量，避免只拿首屏）。
 *
 * Compose 迁移后本文件只保留数据装载逻辑;UI 在 [com.linnaspro.app.ui.space.SpaceFilesSheet]
 * (由 SpaceScreen 依据 [SpaceActivity.filesOpen] 弹出),纯逻辑见
 * [com.linnaspro.app.ui.space.SpaceFilesModel](fileKindOf/groupSpaceFiles/formatFileSize)。
 */

/** 打开文件聚合弹层(仅置状态,Compose 侧响应式弹出)。 */
internal fun SpaceActivity.openFiles() {
    filesOpen = true
}

/** 向前翻页拉全量消息(before 游标,服务端 seq<before 的最近 limit 条,升序返回)。 */
internal suspend fun SpaceActivity.fetchAllFilesPaged(): List<SpaceMessage> =
    withContext(Dispatchers.IO) {
        val bySeq = LinkedHashMap<Long, SpaceMessage>()
        var before = 0L
        var guard = 0
        while (guard < 500) {
            guard += 1
            val r = client.spaceMessages(before = before, limit = 200, conv = activeConv)
            val batch = r.messages
            if (batch.isEmpty()) break
            batch.forEach { bySeq[it.seq] = it }
            val minSeq = batch.minOf { it.seq }
            if (batch.size < 200 || minSeq <= 1L) break
            if (before > 0 && minSeq >= before) break
            before = minSeq
        }
        bySeq.values.sortedBy { it.seq }
    }
