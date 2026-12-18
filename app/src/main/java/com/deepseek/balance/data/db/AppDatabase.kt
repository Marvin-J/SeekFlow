package com.deepseek.balance.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [UsageEntity::class, KeyUsageEntity::class],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun usageDao(): UsageDao
    abstract fun keyUsageDao(): KeyUsageDao

    companion object {
        /** v1 -> v2：新增缓存命中 token 与请求次数两列，历史数据保留 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE usage_records ADD COLUMN cacheHitTokens INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE usage_records ADD COLUMN requestCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v2 -> v3：新增按 API Key 的用量表 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `key_usage` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `date` TEXT NOT NULL,
                        `apiKey` TEXT NOT NULL,
                        `model` TEXT NOT NULL,
                        `inputTokens` INTEGER NOT NULL DEFAULT 0,
                        `outputTokens` INTEGER NOT NULL DEFAULT 0,
                        `cacheHitTokens` INTEGER NOT NULL DEFAULT 0,
                        `requestCount` INTEGER NOT NULL DEFAULT 0,
                        `totalTokens` INTEGER NOT NULL DEFAULT 0,
                        `costAmount` REAL NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_key_usage_date_apiKey_model` " +
                        "ON `key_usage` (`date`, `apiKey`, `model`)"
                )
            }
        }

        /** v4 -> v5：清空按 Key 的历史脏数据（旧版本误解析了 cost 文件），由同步重新写入 */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM `key_usage`")
            }
        }

        /** v5 -> v6：再次清空按 Key 数据（部分行缺失项目名），由同步重新写入 */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM `key_usage`")
            }
        }

        /** v3 -> v4：新增项目名，并把唯一索引扩展到项目 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `key_usage` ADD COLUMN `projectName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("DROP INDEX IF EXISTS `index_key_usage_date_apiKey_model`")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_key_usage_date_apiKey_model_projectName` " +
                        "ON `key_usage` (`date`, `apiKey`, `model`, `projectName`)"
                )
            }
        }
    }
}
