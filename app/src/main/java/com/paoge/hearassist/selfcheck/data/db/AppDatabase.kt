package com.paoge.hearassist.selfcheck.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * ==================== 第二章 Room 持久层 · 数据库 ====================
 *
 * version = 1 建表一步到位（hotword_rules 含 scope/source 全字段，热词功能零 Migration）；
 * version = 2 为「纪要人工修订」加 sessions.summaryOverride（纯加列，不重建表）。
 * version = 3 为「列表差异化」加 sessions.primaryDomain / previewLine（纯加列）。
 * exportSchema 关闭：工程版不留 schema json 产物。
 */
@Database(
    entities = [
        SessionEntity::class,
        TranscriptSegmentEntity::class,
        HotwordRuleEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun sessionDao(): SessionDao
    abstract fun transcriptSegmentDao(): TranscriptSegmentDao
    abstract fun hotwordRuleDao(): HotwordRuleDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * v1 → v2：给 sessions 加 summaryOverride（纪要人工修订覆盖层）。
         * 只加一列、带默认值，不重建表 —— 用户已有的会话与字幕一条不丢。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE sessions ADD COLUMN summaryOverride TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * v2 → v3：列表差异化所需的两个落盘字段。
         * 纯加列带默认值 —— 历史会话自动补成 default / 空预览，一条不丢。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN primaryDomain TEXT NOT NULL DEFAULT 'default'")
                db.execSQL("ALTER TABLE sessions ADD COLUMN previewLine TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sessions ADD COLUMN styleIdx INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE transcript_segments ADD COLUMN filtered INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "qingting.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { INSTANCE = it }
            }
    }
}
