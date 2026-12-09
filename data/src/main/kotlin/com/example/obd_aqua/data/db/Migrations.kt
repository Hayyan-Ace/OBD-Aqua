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

    val ALL = arrayOf(MIGRATION_1_2)
}
