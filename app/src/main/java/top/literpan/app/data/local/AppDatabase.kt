package top.literpan.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AccountEntity::class,
        DirEntryEntity::class,
        DirMetaEntity::class,
        LibraryEntity::class,
        MediaEntryEntity::class,
        EntryActorEntity::class,
        EntryGenreEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun dirDao(): DirDao
    abstract fun libraryDao(): LibraryDao

    companion object {
        /**
         * v1 -> v2：媒体条目新增背景图与缩略图的本地路径。
         * 只是加列，不需要重建表，已入库的数据完整保留。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_entries ADD COLUMN fanartLocalPath TEXT")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN thumbLocalPath TEXT")
            }
        }

        /** v2 -> v3：记录刮削附件的网盘 fileId，用于增量更新判断 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_entries ADD COLUMN nfoRemoteId TEXT")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN posterRemoteId TEXT")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN fanartRemoteId TEXT")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN thumbRemoteId TEXT")
            }
        }

        /** v3 -> v4：新增 metaJson，存 NFO 的额外字段（评分/时长/导演等） */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_entries ADD COLUMN metaJson TEXT NOT NULL DEFAULT '{}'")
            }
        }

        /**
         * v4 -> v5：把演员 / 类型从 JSON 字段拆成关联表，并给评分等字段加独立列。
         *
         * 只做结构变更，不做数据搬迁 —— SQL 里解析 JSON 不可靠，
         * 实际回填由 [LegacyMetaMigrator] 在启动时用 Kotlin 完成，幂等可重跑。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 结构化字段
                db.execSQL("ALTER TABLE media_entries ADD COLUMN originalTitle TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN rating REAL")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN runtimeMinutes INTEGER")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN director TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN premiered TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN studio TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN num TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN countryCode TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN mpaa TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN trailer TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN seriesName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN setName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN tagline TEXT NOT NULL DEFAULT ''")

                // 关联表
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `entry_actors` (
                        `entryId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `role` TEXT NOT NULL DEFAULT '',
                        `thumb` TEXT NOT NULL DEFAULT '',
                        `order` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`entryId`, `name`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entry_actors_name` ON `entry_actors` (`name`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entry_actors_entryId` ON `entry_actors` (`entryId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `entry_genres` (
                        `entryId` TEXT NOT NULL,
                        `genre` TEXT NOT NULL,
                        PRIMARY KEY(`entryId`, `genre`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entry_genres_genre` ON `entry_genres` (`genre`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entry_genres_entryId` ON `entry_genres` (`entryId`)")
            }
        }

        /**
         * v5 -> v6：播放进度结构化。
         *
         * 原来只有一个 `playProgress: Long`，语义不明（秒？百分比？），
         * 而且从来没有代码写入过它。改成毫秒位置 + 总时长 + 是否看完。
         *
         * 旧字段不删（SQLite 删列要重建表，风险大于收益），只是不再读写。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_entries ADD COLUMN playPositionMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN durationMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN lastPlayedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_entries ADD COLUMN playedToEnd INTEGER NOT NULL DEFAULT 0")
                // 「继续观看」列表会按 lastPlayedAt 排序
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_entries_lastPlayedAt ON media_entries (lastPlayedAt)")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "literpan.db"
                )
                    // 1 -> 2：新增 fanart / thumb 本地路径，普通 ALTER 即可，不丢数据
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    // 降级（装了旧版本）时才破坏性回退。
                    //
                    // 注意：**不要**给升级路径加 fallbackToDestructiveMigration。
                    // 那会在迁移失败时静默清空用户数据，比闪退更糟 ——
                    // 用户会以为媒体库凭空消失了。
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                    .also { instance = it }
            }

        /**
         * 关闭并丢弃当前实例，下次 [get] 会重新打开。
         *
         * 导入导出要直接读写 literpan.db 文件，必须先把 Room 关掉 ——
         * 否则 WAL 里还有未落盘的写入，拷出来的库可能缺数据，
         * 替换文件时也可能被已打开的连接持有旧句柄。
         *
         * **调用后所有持有旧 db 引用的仓库都会失效**，
         * 所以导入导出完成后必须重启 App 让容器重建。
         */
        fun closeAndReset() = synchronized(this) {
            runCatching { instance?.close() }
            instance = null
        }
    }
}
