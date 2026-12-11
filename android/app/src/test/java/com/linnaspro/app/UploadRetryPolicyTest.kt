package com.linnaspro.app

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 上传自动重试 / 续传的判定与退避(纯函数,不依赖 Android 运行时)。
 *
 * 背景:以前分片一旦断开就整任务失败,用户点「重试」还会从头重传。现在:
 *  - 断网 / 超时 / 5xx 自动重试,退避后从服务端已收字节续传;
 *  - 暂停取消、4xx 业务错误、需要改密码这些不该重试(重试只会再失败)。
 */
class UploadRetryPolicyTest {

    @Test
    fun `退避按 2 的幂增长并封顶 30 秒`() {
        assertEquals(1000L, uploadRetryDelayMs(1, IOException("x")))
        assertEquals(2000L, uploadRetryDelayMs(2, IOException("x")))
        assertEquals(4000L, uploadRetryDelayMs(3, IOException("x")))
        assertEquals(16000L, uploadRetryDelayMs(5, IOException("x")))
        assertEquals(30000L, uploadRetryDelayMs(6, IOException("x")))
        assertEquals(30000L, uploadRetryDelayMs(20, IOException("x")))
    }

    @Test
    fun `429 按服务端 Retry-After 退避并夹在 1 到 60 秒`() {
        assertEquals(7000L, uploadRetryDelayMs(1, LockoutException(7)))
        assertEquals(1000L, uploadRetryDelayMs(1, LockoutException(0)))
        assertEquals(60000L, uploadRetryDelayMs(1, LockoutException(9999)))
    }

    @Test
    fun `瞬时故障可重试`() {
        assertTrue(isRetryableUploadFailure(IOException("connection reset")))
        assertTrue(isRetryableUploadFailure(RetryableUploadException(503, "服务不可用")))
        assertTrue(isRetryableUploadFailure(LockoutException(5)))
    }

    @Test
    fun `暂停取消与业务错误不重试`() {
        assertFalse(isRetryableUploadFailure(LinNasProClient.UploadInterrupted(cancelled = false)))
        assertFalse(isRetryableUploadFailure(LinNasProClient.UploadInterrupted(cancelled = true)))
        // ApiException 继承 IOException,但它是 4xx 业务错误,重试没有意义。
        assertFalse(isRetryableUploadFailure(ApiException("文件名不合法")))
        assertFalse(isRetryableUploadFailure(PasswordChangeRequiredException("请先改密码")))
        assertFalse(isRetryableUploadFailure(IllegalStateException("boom")))
    }
}
