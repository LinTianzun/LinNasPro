package com.linnaspro.app.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 进程级播放器持有者的外壳行为(1.8.66)。真实接管 ExoPlayer 的路径在真机验证,
 * 这里固定住「初始为空」「释放幂等」这类进程级状态约定。
 */
class DetachedPlayerTest {

    @Test
    fun `初始未持有播放器`() {
        DetachedPlayer.release()
        assertFalse(DetachedPlayer.isHolding)
        assertNull(DetachedPlayer.peek())
        assertTrue(DetachedPlayer.title.isEmpty())
    }

    @Test
    fun `重复释放保持安全`() {
        DetachedPlayer.title = "某部电影"
        DetachedPlayer.release()
        DetachedPlayer.release()
        assertFalse(DetachedPlayer.isHolding)
        assertTrue(DetachedPlayer.title.isEmpty())
    }
}
