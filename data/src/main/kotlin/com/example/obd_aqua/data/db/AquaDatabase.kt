package com.example.obd_aqua.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        TripEntity::class,
        SampleEntity::class,
        AlertEntity::class,
        BaselineBinEntity::class,
        TripSummaryEntity::class,
        DtcEventEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AquaDatabase : RoomDatabase() {
    abstract fun tripDao(): TripDao
    abstract fun sampleDao(): SampleDao
    abstract fun alertDao(): AlertDao
    abstract fun baselineDao(): BaselineDao
    abstract fun tripSummaryDao(): TripSummaryDao
    abstract fun dtcEventDao(): DtcEventDao

    companion object {
        const val NAME = "aqua.db"
    }
}
