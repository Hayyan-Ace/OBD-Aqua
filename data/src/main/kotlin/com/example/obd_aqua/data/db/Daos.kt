package com.example.obd_aqua.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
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

    @Query("SELECT * FROM trip ORDER BY startMs DESC")
    suspend fun all(): List<TripEntity>

    @Query("SELECT * FROM trip WHERE id = :id")
    fun observe(id: Long): Flow<TripEntity?>

    /** Trips never closed, e.g. because the app was killed mid-trip. */
    @Query("SELECT * FROM trip WHERE endMs IS NULL")
    suspend fun open(): List<TripEntity>

    @Query("DELETE FROM trip WHERE id = :id")
    suspend fun delete(id: Long)

    /** Finished car trips since [fromMs]: the learning period counts these. */
    @Query("SELECT COUNT(*) FROM trip WHERE source = 'CAR' AND endMs IS NOT NULL AND startMs >= :fromMs")
    fun observeCarTripsSince(fromMs: Long): Flow<Int>

    @Query("SELECT COALESCE(SUM(engineOnS), 0) FROM trip WHERE source = 'CAR' AND endMs IS NOT NULL AND startMs >= :fromMs")
    fun observeCarEngineSecondsSince(fromMs: Long): Flow<Double>

    @Query("UPDATE trip SET alertCount = alertCount + 1 WHERE id = :id")
    suspend fun countAlert(id: Long)

    @Query("DELETE FROM trip WHERE source = :source AND endMs IS NOT NULL")
    suspend fun deleteFinished(source: TripSource): Int
}

@Dao
interface SampleDao {
    /** Two readings of one signal in the same millisecond keep the first (composite primary key). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(samples: List<SampleEntity>)

    @Query("SELECT * FROM sample WHERE tripId = :tripId AND timestampMs BETWEEN :fromMs AND :toMs ORDER BY timestampMs")
    suspend fun window(tripId: Long, fromMs: Long, toMs: Long): List<SampleEntity>

    @Query("SELECT * FROM sample WHERE tripId = :tripId ORDER BY timestampMs")
    suspend fun forTrip(tripId: Long): List<SampleEntity>

    @Query("SELECT * FROM sample WHERE tripId = :tripId AND signalId = :signalId ORDER BY timestampMs")
    suspend fun forTripSignal(tripId: Long, signalId: String): List<SampleEntity>

    @Query("SELECT DISTINCT signalId FROM sample WHERE tripId = :tripId")
    suspend fun signalsOf(tripId: Long): List<String>

    @Query("SELECT MAX(timestampMs) FROM sample WHERE tripId = :tripId")
    suspend fun lastTime(tripId: Long): Long?

    @Query("SELECT COUNT(*) FROM sample WHERE tripId = :tripId")
    suspend fun count(tripId: Long): Int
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

    @Query("SELECT * FROM alert ORDER BY timeMs")
    suspend fun all(): List<AlertEntity>

    @Query("SELECT alert.*, trip.source AS source FROM alert LEFT JOIN trip ON trip.id = alert.tripId ORDER BY alert.timeMs DESC")
    fun observeWithSource(): Flow<List<AlertWithSource>>

    @Query("SELECT alert.*, trip.source AS source FROM alert LEFT JOIN trip ON trip.id = alert.tripId WHERE alert.id = :id")
    fun observeWithSource(id: Long): Flow<AlertWithSource?>

    @Query("SELECT * FROM alert WHERE id = :id")
    fun observe(id: Long): Flow<AlertEntity?>

    @Query("SELECT * FROM alert WHERE id = :id")
    suspend fun get(id: Long): AlertEntity?

    /** Cylinders the misfire rule flagged on the last finished car trip before [beforeMs]. */
    @Query(
        "SELECT alert.signalId FROM alert JOIN trip ON trip.id = alert.tripId WHERE alert.ruleId = 'misfire' AND trip.id = " +
            "(SELECT id FROM trip WHERE source = 'CAR' AND endMs IS NOT NULL AND startMs < :beforeMs ORDER BY startMs DESC LIMIT 1)",
    )
    suspend fun misfireSignalsOfLastCarTrip(beforeMs: Long): List<String>

    @Query("DELETE FROM alert WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface BaselineDao {
    @Upsert
    suspend fun upsert(bins: List<BaselineBinEntity>)

    @Query("SELECT * FROM baseline_bin WHERE signalId = :signalId")
    suspend fun forSignal(signalId: String): List<BaselineBinEntity>

    @Query("SELECT * FROM baseline_bin")
    suspend fun all(): List<BaselineBinEntity>

    @Query("SELECT * FROM baseline_bin")
    fun observeAll(): Flow<List<BaselineBinEntity>>

    @Query("DELETE FROM baseline_bin")
    suspend fun deleteAll()
}

@Dao
interface TripSummaryDao {
    @Upsert
    suspend fun upsert(summary: TripSummaryEntity)

    @Query("SELECT trip_summary.* FROM trip_summary JOIN trip ON trip.id = trip_summary.tripId ORDER BY trip.startMs")
    fun observeAll(): Flow<List<TripSummaryEntity>>

    @Query("SELECT * FROM trip_summary WHERE tripId = :tripId")
    suspend fun get(tripId: Long): TripSummaryEntity?

    @Query("SELECT * FROM trip_summary")
    suspend fun all(): List<TripSummaryEntity>

    /** Summaries of finished car trips with their start times, oldest first (Layer 4 history). */
    @Query(
        "SELECT trip_summary.*, trip.startMs AS startMs FROM trip_summary JOIN trip ON trip.id = trip_summary.tripId " +
            "WHERE trip.source = 'CAR' AND trip.endMs IS NOT NULL ORDER BY trip.startMs",
    )
    fun observeCarHistory(): Flow<List<TripSummaryWithTime>>

    @Query(
        "SELECT trip_summary.*, trip.startMs AS startMs FROM trip_summary JOIN trip ON trip.id = trip_summary.tripId " +
            "WHERE trip.source = 'CAR' AND trip.endMs IS NOT NULL ORDER BY trip.startMs",
    )
    suspend fun carHistory(): List<TripSummaryWithTime>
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

    @Query("DELETE FROM dtc_event WHERE timeMs BETWEEN :fromMs AND :toMs")
    suspend fun deleteBetween(fromMs: Long, toMs: Long): Int
}

@Dao
interface Mode06Dao {
    @Insert
    suspend fun insertAll(results: List<Mode06ResultEntity>)

    @Query("SELECT * FROM mode06_result WHERE mid = :mid AND tid = :tid AND timeMs >= :sinceMs ORDER BY timeMs")
    suspend fun history(mid: Int, tid: Int, sinceMs: Long): List<Mode06ResultEntity>

    @Query("SELECT COUNT(*) FROM mode06_result")
    suspend fun count(): Int

    @Query("SELECT * FROM mode06_result WHERE tripId = :tripId ORDER BY timeMs")
    suspend fun forTrip(tripId: Long): List<Mode06ResultEntity>

    @Query("DELETE FROM mode06_result WHERE timeMs BETWEEN :fromMs AND :toMs")
    suspend fun deleteBetween(fromMs: Long, toMs: Long): Int
}

@Dao
interface HvBlockDao {
    @Upsert
    suspend fun upsertAll(rows: List<HvBlockTripEntity>)

    @Query("SELECT * FROM hv_block_trip WHERE tripId = :tripId ORDER BY block")
    suspend fun forTrip(tripId: Long): List<HvBlockTripEntity>

    @Query("SELECT * FROM hv_block_trip")
    suspend fun all(): List<HvBlockTripEntity>

    /** Finished car trips with HV block samples but no block rows (recorded before v0.7.0). */
    @Query(
        "SELECT trip.id FROM trip WHERE trip.source = 'CAR' AND trip.endMs IS NOT NULL " +
            "AND EXISTS (SELECT 1 FROM sample WHERE sample.tripId = trip.id AND sample.signalId = 'hv_block_v_01') " +
            "AND NOT EXISTS (SELECT 1 FROM hv_block_trip WHERE hv_block_trip.tripId = trip.id)",
    )
    suspend fun tripsToBackfill(): List<Long>

    /** Finished car trips' block rows with their start times, oldest first (Layer 4 history). */
    @Query(
        "SELECT hv_block_trip.*, trip.startMs AS startMs FROM hv_block_trip JOIN trip ON trip.id = hv_block_trip.tripId " +
            "WHERE trip.source = 'CAR' AND trip.endMs IS NOT NULL ORDER BY trip.startMs, hv_block_trip.block",
    )
    suspend fun carHistory(): List<HvBlockTripWithTime>

    @Query(
        "SELECT hv_block_trip.*, trip.startMs AS startMs FROM hv_block_trip JOIN trip ON trip.id = hv_block_trip.tripId " +
            "WHERE trip.source = 'CAR' AND trip.endMs IS NOT NULL ORDER BY trip.startMs, hv_block_trip.block",
    )
    fun observeCarHistory(): Flow<List<HvBlockTripWithTime>>
}
