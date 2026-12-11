package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 上传「自动重试 + 断点续传」守卫（2026-12-11）。
 *
 * 回归背景：以前分片一断就整任务失败，用户点重试还会**从头重传**（服务端给同名文件
 * 分配「名字 (1)」新会话）。修复分三层，这里把它们钉住，避免有人「简化」掉：
 *
 * 1. 服务端 init 支持 `uploadId` 续传并优先复用同名同大小的活跃会话（Go 侧由
 *    `server/upload_test.go` 的 TestUploadInit* 覆盖）；
 * 2. 客户端分片失败要退避重试，并从服务端已收字节续传（`resyncReceived`）；
 * 3. 上传服务要把会话 ID 持久化并在重试时带上（`resumeUploadId`）。
 */
class UploadResumeGuardTest {

    private fun root(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("app/src/main", "android/app/src/main")) {
                val d = File(dir, candidate)
                if (File(d, "java").isDirectory) return File(d, "java/com/linnaspro/app")
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    @Test
    fun 分片失败必须退避重试并从已收字节续传() {
        val root = root() ?: return
        val client = File(root, "ClientUpload.kt").readText()
        assertTrue("分片失败要重试", client.contains("UPLOAD_CHUNK_RETRY_MAX"))
        assertTrue("要按次数退避", client.contains("uploadRetryDelayMs"))
        assertTrue("重试前要回服务端核对已收字节", client.contains("resyncReceived"))
        assertTrue("续传要重新定位输入流", client.contains("seekInput(input, sent"))
        assertTrue("重试要能区分暂停/取消", client.contains("isRetryableUploadFailure"))
        assertTrue("续传凭据要能带进 init", client.contains("resumeUploadId"))
    }

    @Test
    fun 上传服务要持久化会话ID并在重试时复用() {
        val root = root() ?: return
        val svc = File(root, "upload/UploadService.kt").readText()
        assertTrue("任务要记住 uploadId", svc.contains("var uploadId: String"))
        assertTrue("uploadId 要持久化", svc.contains(".put(\"uploadId\", t.uploadId)"))
        assertTrue("恢复时读回 uploadId", svc.contains("t.uploadId = o.optString(\"uploadId\")"))
        assertTrue("重试时带上续传凭据", svc.contains("resumeUploadId = task.uploadId.ifBlank { null }"))
        assertTrue("整任务级别也要自动重试", svc.contains("isRetryableUploadFailure(e)"))
    }
}
