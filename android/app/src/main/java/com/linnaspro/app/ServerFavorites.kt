package com.linnaspro.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 服务端收藏(与 Web 端、其它设备同一份数据)+ 本机缓存的薄封装。
 *
 * 背景:Android 早期只用本机 Room 存收藏,Web 上收藏的文件在手机上「我的收藏」是空的。
 * 现在一律以服务端 /api/favorites 为准,写入后回填 Room 缓存,断网时仍能显示上次同步的状态。
 */
object ServerFavorites {
    private const val TTL_MS = 15_000L
    @Volatile private var cache: List<FavoritesStore.Ref>? = null
    @Volatile private var cachedAt = 0L

    /** 收藏列表:优先服务端,失败回退本机缓存。 */
    suspend fun list(ctx: Context, client: LinNasProClient): List<FavoritesStore.Ref> {
        val now = System.currentTimeMillis()
        cache?.let { if (now - cachedAt < TTL_MS) return it }
        val remote = runCatching {
            withContext(Dispatchers.IO) { client.favoritesList() }
        }.getOrNull()
        val list = if (remote != null) {
            val refs = remote.filter { it.vpath.startsWith("/lib") }
                .map { FavoritesStore.Ref(it.vpath, it.name, it.isDir) }
            // 老版本只把收藏写在本机 Room,升级后服务端还是空的 —— 这时把本机已有收藏
            // 反向补推一次,用户不会看到「我的收藏突然空了」。
            val local = FavoritesStore.favorites(ctx).filter { it.vpath.startsWith("/lib") }
            if (refs.isEmpty() && local.isNotEmpty()) {
                runCatching {
                    withContext(Dispatchers.IO) { local.forEach { client.favoriteAdd(it.vpath) } }
                }
                runCatching { FavoritesStore.replaceAll(ctx, local) }
                local
            } else {
                runCatching { FavoritesStore.replaceAll(ctx, refs) }
                refs
            }
        } else {
            FavoritesStore.favorites(ctx).filter { it.vpath.startsWith("/lib") }
        }
        cache = list
        cachedAt = now
        return list
    }

    suspend fun isFavorite(ctx: Context, client: LinNasProClient, vpath: String): Boolean =
        list(ctx, client).any { it.vpath == vpath }

    /**
     * 切换收藏并返回切换后的状态(true = 现在已收藏)。
     * 服务端失败时不改本地状态并返回 null,让调用方能够提示失败而不是把旧状态当成成功。
     */
    suspend fun toggle(ctx: Context, client: LinNasProClient, ref: FavoritesStore.Ref): Boolean? {
        val nowFavorite = !isFavorite(ctx, client, ref.vpath)
        val sent = runCatching {
            withContext(Dispatchers.IO) {
                if (nowFavorite) client.favoriteAdd(ref.vpath) else client.favoriteRemove(ref.vpath)
            }
        }
        if (sent.isFailure) return null
        runCatching { FavoritesStore.setFavorite(ctx, ref, nowFavorite) }
        cache = if (nowFavorite) {
            listOf(ref) + cache.orEmpty().filterNot { it.vpath == ref.vpath }
        } else {
            cache.orEmpty().filterNot { it.vpath == ref.vpath }
        }
        cachedAt = System.currentTimeMillis()
        return nowFavorite
    }

    fun invalidate() {
        cache = null
        cachedAt = 0L
    }
}
