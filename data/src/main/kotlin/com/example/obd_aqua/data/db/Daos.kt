package com.example.obd_aqua.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import com.example.obd_aqua.obd.dtc.DtcType
import kotlinx.coroutines.flow.Flow

@Dao
interface TripDao {
    @Insert
    suspend fun insert(trip: TripEntity): Long

    @Upsert
    suspend fun upsert(trip: TripEntity)

    @Query("SELECT * FROM trip WHERE id = :id")
    suspend fun get(id: Long): TripEntity?

    @Query("SELECT * FROM trip ORDER BY startMs DESC")
    fun observeAll(): Flow<List<TripEntity>>
}

@Dao
interface SampleDao {
    @Insert
    suspend fun insertAll(samples: List<SampleEntity>)

    @Query("SELECT * FROM sample WHERE tripId = :tripId AND timestampMs BETWEEN :fromMs AND :toMs ORDER BY timestampMs")
    suspend fun window(tripId: Long, fromMs: Long, toMs: Long): List<SampleEntity>

    @Query("SELECT * FROM sample WHERE tripId = :tripId ORDER BY timestampMs")
    suspend fun forTrip(tripId: Long): List<SampleEntity>
}

@Dao
interface AlertDao {
    @Insert
    suspend fun insert(alert: AlertEntity): Long

    @Query("UPDATE alert SET feedback = :feedback WHERE id = :id")
    suspend fun setFeedback(id: Long, feedback: AlertFeedback?)

    @Query("SELECT * FROM alert ORDER BY timeMs DESC")
    fun observeAll(): Flow<List<AlertEntity>>

    @Query("SELECT * FROM alert WHERE tripId = :tripId ORDER BY timeMs")
    suspend fun forTrip(tripId: Long): List<AlertEntity>
}

@Dao
interface BaselineDao {
    @Upsert
    suspend fun upsert(bins: List<BaselineBinEntity>)

    @Query("SELECT * FROM baseline_bin WHERE signalId = :signalId")
    suspend fun forSignal(signalId: String): List<BaselineBinEntity>

    @Query("SELECT * FROM baseline_bin")
    suspend fun all(): List<BaselineBinEntity>
}

@Dao
interface TripSummaryDao {
    @Upsert
    suspend fun upsert(summary: TripSummaryEntity)

    @Query("SELECT trip_summary.* FROM trip_summary JOIN trip ON trip.id = trip_summary.tripId ORDER BY trip.startMs")
    fun observeAll(): Flow<List<TripSummaryEntity>>
}

@Dao
interface DtcEventDao {
    @Insert
    suspend fun insert(event: DtcEventEntity): Long

    @Query("SELECT COUNT(*) > 0 FROM dtc_event WHERE code = :code AND type = :type")
    suspend fun seenBefore(code: String, type: DtcType): Boolean

    @Query("SELECT * FROM dtc_event ORDER BY timeMs DESC")
    fun observeAll(): Flow<List<DtcEventEntity>>

    /** When [code] of [type] was first seen, or null if never. */
    @Query("SELECT MIN(timeMs) FROM dtc_event WHERE code = :code AND type = :type")
    suspend fun firstSeen(code: String, type: DtcType): Long?
}

@Dao
interface Mode06Dao {
    @Insert
    suspend fun insertAll(results: List<Mode06ResultEntity>)

    @Query("SELECT * FROM mode06_result WHERE mid = :mid AND tid = :tid AND timeMs >= :sinceMs ORDER BY timeMs")
    suspend fun history(mid: Int, tid: Int, sinceMs: Long): List<Mode06ResultEntity>

    @Query("SELECT COUNT(*) FROM mode06_result")
    suspend fun count(): Int
}
