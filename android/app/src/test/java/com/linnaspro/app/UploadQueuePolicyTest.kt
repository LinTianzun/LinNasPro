package com.linnaspro.app

import com.linnaspro.app.upload.UploadQueuePolicy
import com.linnaspro.app.upload.UploadService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 失败聚合策略单测:文件页「N 个文件上传失败 · 重试」与批量重试共用这份判定,
 * 关键是带原因的持久化状态(「失败: timeout」)不能漏统计,也不能把「已取消」算进来。
 */
class UploadQueuePolicyTest {

    private val prefix = UploadService.ST_FAILED

    @Test
    fun `带原因的失败态可识别`() {
        assertTrue(UploadQueuePolicy.isFailed("失败: java.io.IOException: 断线", prefix))
        assertTrue(UploadQueuePolicy.isFailed("失败: timeout", prefix))
        assertTrue(UploadQueuePolicy.isFailed(prefix, prefix))
    }

    @Test
    fun `非失败态不算失败`() {
        assertFalse(UploadQueuePolicy.isFailed("已完成", prefix))
        assertFalse(UploadQueuePolicy.isFailed("上传中", prefix))
        assertFalse(UploadQueuePolicy.isFailed("已暂停", prefix))
        assertFalse(UploadQueuePolicy.isFailed("已取消", prefix))
        assertFalse(UploadQueuePolicy.isFailed("", prefix))
    }

    @Test
    fun `空前缀不会把所有状态都判成失败`() {
        assertFalse(UploadQueuePolicy.isFailed("已完成", ""))
        assertFalse(UploadQueuePolicy.isFailed("", ""))
    }

    @Test
    fun `聚合计数只统计失败项`() {
        val states = listOf(
            "完成",
            "上传中",
            "失败: timeout",
            "已取消",
            "失败: java.io.IOException",
            "排队中",
        )
        assertEquals(2, UploadQueuePolicy.failedCount(states, prefix))
        assertEquals(0, UploadQueuePolicy.failedCount(emptyList(), prefix))
        assertEquals(1, UploadQueuePolicy.failedCount(listOf("失败: 服务端拒绝"), prefix))
    }

    @Test
    fun `并行上传数按服务端设置归一`() {
        // 并行数不再是写死的常量:读服务端 maxUploads(1..16),空/非法回退兜底 3 路。
        assertEquals(3, UploadQueuePolicy.clampConcurrency(null))
        assertEquals(3, UploadQueuePolicy.clampConcurrency(""))
        assertEquals(3, UploadQueuePolicy.clampConcurrency("abc"))
        assertEquals(8, UploadQueuePolicy.clampConcurrency("8"))
        assertEquals(1, UploadQueuePolicy.clampConcurrency("0"))
        assertEquals(16, UploadQueuePolicy.clampConcurrency("99"))
        // 下载并发缺省跟随服务端 maxDownloads(3),非法值归一到 1..16。
        assertEquals(3, UploadQueuePolicy.clampConcurrency(null, 3))
        assertEquals(6, UploadQueuePolicy.clampConcurrency("6", 3))
        assertEquals(1, UploadQueuePolicy.clampConcurrency("-2", 3))
    }
}
