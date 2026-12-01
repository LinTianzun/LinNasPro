package com.linnaspro.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Phase C2:Room 本地数据库。
 *
 * 收纳按「键 → 值」存储的跨端持久化数据(收藏 / 播放进度 / 离线缓存 / 传输任务),
 * 替代原先散落在各 Store 里的 SharedPreferences + JSON 编解码。
 * 单例经 [get] 取;进程内只建一次,线程安全由 Room 保证。
 */
@Database(
    entities = [
        PlaybackEntity::class,
        OfflineEntity::class,
        TransferEntity::class,
        FavoriteEntity::class,
        RecentEntity::class,
        SearchEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun playbackDao(): PlaybackDao
    abstract fun offlineDao(): OfflineDao
    abstract fun transferDao(): TransferDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun recentDao(): RecentDao
    abstract fun searchDao(): SearchDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "linnas_room.db",
                )
                    // 这些表都是小型键值数据,且迁移后大量调用点仍是同步 API
                    // (如传输页每秒刷新离线任务);允许主线程查询以避免崩溃,单次开销很小。
                    .allowMainThreadQueries()
                    .build().also { instance = it }
            }
    }
}
