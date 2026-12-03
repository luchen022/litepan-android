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
    ],
    version = 4,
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    // 仅当降级（装了旧版本）时才破坏性回退
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                    .also { instance = it }
            }
    }
}
