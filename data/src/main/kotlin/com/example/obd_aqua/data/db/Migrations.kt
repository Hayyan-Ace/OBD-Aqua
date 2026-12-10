package com.example.obd_aqua.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema migrations. SQL is copied from the exported schema JSON in `data/schemas/` so Room's
 * validation matches. Every schema change bumps the version and adds a migration here: an
 * uninstall or destructive fallback would wipe learned baselines.
 */
object Migrations {

    /** v2 (M3): `dtc_event.ecu` and the `mode06_result` table. */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `dtc_event` ADD COLUMN `ecu` TEXT")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `mode06_result` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`tripId` INTEGER, `timeMs` INTEGER NOT NULL, `ecu` TEXT NOT NULL, `mid` INTEGER NOT NULL, " +
                    "`tid` INTEGER NOT NULL, `uasid` INTEGER NOT NULL, `value` INTEGER NOT NULL, " +
                    "`min` INTEGER NOT NULL, `max` INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_mode06_result_mid_tid_timeMs` ON `mode06_result` (`mid`, `tid`, `timeMs`)",
            )
        }
    }

    /** v3 (M5): where a trip's data came from, its session log, fuel estimate and top speed. */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `trip` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'CAR'")
            db.execSQL("ALTER TABLE `trip` ADD COLUMN `sessionId` TEXT")
            db.execSQL("ALTER TABLE `trip` ADD COLUMN `fuelL` REAL")
            db.execSQL("ALTER TABLE `trip` ADD COLUMN `maxSpeedKmh` REAL")
        }
    }

    /** v4 (M6): a baseline bin's tolerance, widened by "This is normal". */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `baseline_bin` ADD COLUMN `toleranceScale` REAL NOT NULL DEFAULT 1.0")
        }
    }

    /** v5 (M4): per-trip HV block resistance. */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `hv_block_trip` (`tripId` INTEGER NOT NULL, `block` INTEGER NOT NULL, " +
                    "`resistanceMOhm` REAL NOT NULL, `restOffsetMv` REAL NOT NULL, `pairs` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`tripId`, `block`), FOREIGN KEY(`tripId`) REFERENCES `trip`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
        }
    }

    val ALL = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
}
