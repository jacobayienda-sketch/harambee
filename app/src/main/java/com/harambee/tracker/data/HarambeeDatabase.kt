package com.harambee.tracker.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Campaign::class, Contribution::class, ContributorAlias::class, Collector::class, Member::class, ActivityEntry::class, Expense::class, SyncTombstone::class],
    version = 5,
    exportSchema = true,
)
abstract class HarambeeDatabase : RoomDatabase() {
    abstract fun dao(): HarambeeDao

    companion object {
        fun create(context: Context): HarambeeDatabase =
            Room.databaseBuilder(context, HarambeeDatabase::class.java, "harambee.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) = createTriggers(db)
                })
                .build()

        /** For tests: an in-memory database with the same triggers. */
        fun inMemory(context: Context): HarambeeDatabase =
            Room.inMemoryDatabaseBuilder(context, HarambeeDatabase::class.java)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) = createTriggers(db)
                })
                .build()

        /**
         * Triggers keep `updatedAt` current on every insert/update (so live sharing can't miss a change).
         * Saves made from an object read earlier carry an old `updatedAt`, so any save that doesn't move it
         * forward is stamped with the current time; only sync (applying a newer remote change) sets it explicitly
         * and remember deletions of shared records so the rest of the team removes them too.
         */
        fun createTriggers(db: SupportSQLiteDatabase) {
            // Milliseconds, like System.currentTimeMillis() (strftime('%s') only has seconds).
            val now = "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)"
            for (table in listOf("contributions", "expenses")) {
                val kind = if (table == "contributions") "c" else "e"
                db.execSQL("CREATE TRIGGER IF NOT EXISTS `${table}_stamp_insert` AFTER INSERT ON `$table` WHEN NEW.updatedAt = 0 BEGIN UPDATE `$table` SET updatedAt = $now WHERE id = NEW.id; END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS `${table}_stamp_update` AFTER UPDATE ON `$table` WHEN NEW.updatedAt <= OLD.updatedAt BEGIN UPDATE `$table` SET updatedAt = MAX($now, OLD.updatedAt + 1) WHERE id = NEW.id; END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS `${table}_tombstone` AFTER DELETE ON `$table` WHEN OLD.remoteId IS NOT NULL BEGIN INSERT OR REPLACE INTO `sync_tombstones` (remoteId, campaignId, kind, at) VALUES (OLD.remoteId, OLD.campaignId, '$kind', $now); END")
            }
        }

        /** Adds collectors, members groups and the fields that link to them; existing records are kept. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `memberGroup` TEXT")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `expectedCents` INTEGER")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `collectorId` INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collectors` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `campaignId` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, `phone` TEXT NOT NULL, FOREIGN KEY(`campaignId`) REFERENCES `campaigns`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_collectors_campaignId` ON `collectors` (`campaignId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `members` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `groupName` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `phone` TEXT, `createdAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_members_groupName` ON `members` (`groupName`)")
            }
        }

        /** Adds the activity log. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `activity_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `at` INTEGER NOT NULL, " +
                        "`campaignId` INTEGER, `contributionId` INTEGER, `action` TEXT NOT NULL, `detail` TEXT NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_log_campaignId` ON `activity_log` (`campaignId`)")
            }
        }

        /** Adds privacy settings, anonymous contributors and "counted at" times. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `nameDisplay` TEXT NOT NULL DEFAULT 'FULL'")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `showAmounts` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `lastSharedAt` INTEGER")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `anonymous` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `countedAt` INTEGER")
                db.execSQL("UPDATE `contributions` SET `countedAt` = `createdAt` WHERE `status` = 'COUNTED'")
            }
        }

        /** Adds expenses, attachments, dues and templates, and live-sharing fields. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'HARAMBEE'")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `duesPeriod` TEXT")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `template` TEXT")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `shareId` TEXT")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `shareKey` TEXT")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `publicId` TEXT")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `syncCursor` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `campaigns` ADD COLUMN `lastSyncAt` INTEGER")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `photoPath` TEXT")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `voicePath` TEXT")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `remoteId` TEXT")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `contributions` ADD COLUMN `addedBy` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `expenses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `campaignId` INTEGER NOT NULL, " +
                        "`kind` TEXT NOT NULL, `category` TEXT NOT NULL, `description` TEXT NOT NULL, `amountCents` INTEGER NOT NULL, " +
                        "`paidAt` INTEGER NOT NULL, `paidTo` TEXT NOT NULL, `mpesaCode` TEXT, `photoPath` TEXT, `voicePath` TEXT, " +
                        "`remoteId` TEXT, `updatedAt` INTEGER NOT NULL DEFAULT 0, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`campaignId`) REFERENCES `campaigns`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expenses_campaignId` ON `expenses` (`campaignId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_expenses_mpesaCode` ON `expenses` (`mpesaCode`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_tombstones` (`remoteId` TEXT NOT NULL, `campaignId` INTEGER, `kind` TEXT NOT NULL, " +
                        "`at` INTEGER NOT NULL, PRIMARY KEY(`remoteId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_tombstones_campaignId` ON `sync_tombstones` (`campaignId`)")
                // Existing records get a "last changed" time so they can be shared too.
                db.execSQL("UPDATE `contributions` SET `updatedAt` = MAX(`createdAt`, 1) WHERE `updatedAt` = 0")
                createTriggers(db)
            }
        }
    }
}
