package com.thermoguard.obd.data.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long? = null,
    val simulated: Boolean,
    val scenario: String? = null,
    val deviceName: String? = null,
    val maxCoolantC: Double? = null,
    val avgCoolantC: Double? = null,
    val warningCount: Int = 0,
    val criticalCount: Int = 0,
    val secondsAbove105: Double = 0.0,
    val secondsIdleEngineOn: Double = 0.0,
    val disconnectCount: Int = 0,
)

@Entity(
    tableName = "samples",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class SampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val timestamp: Long,
    val coolantC: Double?,
    val rpm: Double?,
    val speedKmh: Double?,
    val engineLoadPct: Double?,
    val voltageV: Double?,
    val trendCPerMin: Double?,
    val thermalState: String,
    val dataQuality: String,
)

@Entity(
    tableName = "events",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val timestamp: Long,
    /** WARNING, CRITICAL, DISCONNECT, RECONNECT, MONITORING_LOST, IDLE_ANOMALY, RAPID_RISE */
    val type: String,
    val message: String,
    val coolantC: Double? = null,
)

@Dao
interface SessionDao {
    @Insert suspend fun insert(s: SessionEntity): Long
    @Update suspend fun update(s: SessionEntity)
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun get(id: Long): SessionEntity?
    @Query("SELECT * FROM sessions WHERE id = :id") fun observe(id: Long): Flow<SessionEntity?>
    @Query("SELECT * FROM sessions ORDER BY startedAt DESC") fun observeAll(): Flow<List<SessionEntity>>
    @Query("DELETE FROM sessions WHERE id = :id") suspend fun delete(id: Long)

    @Insert suspend fun insertSamples(s: List<SampleEntity>)
    @Query("SELECT * FROM samples WHERE sessionId = :id ORDER BY timestamp") suspend fun samples(id: Long): List<SampleEntity>

    @Insert suspend fun insertEvent(e: EventEntity)
    @Query("SELECT * FROM events WHERE sessionId = :id ORDER BY timestamp") suspend fun events(id: Long): List<EventEntity>
    @Query("SELECT COUNT(*) FROM events WHERE sessionId = :id AND type = :type") suspend fun countEvents(id: Long, type: String): Int
}

@Database(entities = [SessionEntity::class, SampleEntity::class, EventEntity::class], version = 1, exportSchema = true)
abstract class ThermoGuardDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao

    companion object {
        @Volatile private var instance: ThermoGuardDatabase? = null

        fun get(context: Context): ThermoGuardDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, ThermoGuardDatabase::class.java, "thermoguard.db")
                .addCallback(closeOrphans)
                .build().also { instance = it }
        }

        /**
         * Al abrir la base en un proceso nuevo ninguna sesion puede estar en curso: las que quedaron
         * abiertas (Android mato el proceso, reinstalacion) se cierran con lo que alcanzo a guardarse.
         */
        private val closeOrphans = object : Callback() {
            override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    UPDATE sessions SET
                      endedAt = COALESCE((SELECT MAX(timestamp) FROM samples WHERE sessionId = sessions.id), startedAt),
                      maxCoolantC = (SELECT MAX(coolantC) FROM samples WHERE sessionId = sessions.id),
                      avgCoolantC = (SELECT AVG(coolantC) FROM samples WHERE sessionId = sessions.id),
                      warningCount = (SELECT COUNT(*) FROM events WHERE sessionId = sessions.id AND type IN ('WARNING','IDLE_ANOMALY','RAPID_RISE')),
                      criticalCount = (SELECT COUNT(*) FROM events WHERE sessionId = sessions.id AND type = 'CRITICAL'),
                      disconnectCount = (SELECT COUNT(*) FROM events WHERE sessionId = sessions.id AND type = 'DISCONNECT')
                    WHERE endedAt IS NULL
                    """.trimIndent()
                )
            }
        }
    }
}
