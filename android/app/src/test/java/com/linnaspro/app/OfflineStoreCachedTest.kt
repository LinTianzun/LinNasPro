package com.linnaspro.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner

/**
 * 回归:localFileCached(主线程热路径)必须核对文件实际长度与登记的 size。
 *
 * 之前只看 `isFile`,截断/损坏的离线缓存会被当成有效缓存交给 ExoPlayer 的 file:// 源,
 * Media3 的 Matroska 提取器在坏容器上直接报 ERROR_CODE_PARSING_CONTAINER_MALFORMED,
 * 而且因为走本地 file://,服务端一条 /api/raw 或 /api/stream 请求都看不到。
 */
@RunWith(RobolectricTestRunner::class)
class OfflineStoreCachedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val vpath = "/lib1/test/truncated.mkv"
    private val cached: File get() = OfflineStore.fileFor(ctx, vpath)

    /** doneIndex 是私有索引(只读主线程热路径);测试用反射注入,不碰 Room。 */
    private fun setDoneIndex(index: Map<String, Long>) {
        val f = OfflineStore::class.java.getDeclaredField("doneIndex")
        f.isAccessible = true
        f.set(OfflineStore, index)
    }

    @Before
    fun setUp() {
        Prefs.init(RuntimeEnvironment.getApplication())
        ServerConfig.baseUrl = "http://192.168.1.2:52780"
        ServerConfig.sessionUser = "alice"
        setDoneIndex(emptyMap())
        cached.delete()
    }

    @After
    fun tearDown() {
        setDoneIndex(emptyMap())
        cached.delete()
    }

    @Test
    fun matchingLengthIsReturnedAsValidCache() {
        cached.parentFile?.mkdirs()
        cached.writeBytes(ByteArray(100))
        setDoneIndex(mapOf(scopedVpath(vpath) to 100L))
        assertEquals(cached, OfflineStore.localFileCached(ctx, vpath))
    }

    @Test
    fun truncatedCacheIsRejectedAndCleanedUp() {
        cached.parentFile?.mkdirs()
        cached.writeBytes(ByteArray(50)) // 登记 size 100,实际只有 50 → 截断
        setDoneIndex(mapOf(scopedVpath(vpath) to 100L))

        assertNull("长度不符的缓存不能当有效缓存", OfflineStore.localFileCached(ctx, vpath))

        // 坏文件会被异步删除(最多等 3 秒)
        val deadline = System.currentTimeMillis() + 3_000
        while (cached.exists() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertFalse("损坏的缓存文件应被清理", cached.exists())
    }

    @Test
    fun unknownVpathStillReturnsNull() {
        assertNull(OfflineStore.localFileCached(ctx, "/lib1/not-cached.mkv"))
        assertNull(OfflineStore.localFileCached(ctx, null))
    }

    @Test
    fun batchCachedMapAlsoDropsTruncatedFile() {
        cached.parentFile?.mkdirs()
        cached.writeBytes(ByteArray(10))
        setDoneIndex(mapOf(scopedVpath(vpath) to 999L))
        assertFalse(OfflineStore.localFilesCached(ctx, listOf(vpath)).containsKey(vpath))
    }

    @Test
    fun otherServerDoesNotHitThisServerCache() {
        cached.parentFile?.mkdirs()
        cached.writeBytes(ByteArray(100))
        // 登记在「本服务器」作用域下,但查另一个服务器的同 vpath → 不得命中。
        setDoneIndex(mapOf(scopedVpath(vpath) to 100L))
        ServerConfig.baseUrl = "http://10.0.0.5:52790"
        ServerConfig.sessionUser = "bob"
        assertNull("切换服务器后不得命中旧服务器的缓存", OfflineStore.localFileCached(ctx, vpath))
    }
}
