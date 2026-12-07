package com.linnaspro.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun playbackDao(): PlaybackDao
    abstract fun offlineDao(): OfflineDao
    abstract fun transferDao(): TransferDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun recentDao(): RecentDao
    abstract fun searchDao(): SearchDao

    companion object {
        /** v1 → v2:离线缓存表增加「入队时间 / 最近访问时间」,供下载队列排序与超限清理使用。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE offline ADD COLUMN addedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE offline ADD COLUMN lastAccess INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "linnas_room.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    // B5:不再允许主线程查库 —— 漏改的调用点会直接抛异常。
                    // 主线程热路径改读 OfflineStore 的内存索引;其余调用点都包在
                    // withContext(Dispatchers.IO) 里,新增调用点必须同样处理。
                    .build().also { instance = it }
            }
    }
}
