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
    /** v3. Km del viaje (velocidad integrada, acotada por el contador 0131 si existe). */
    val distanceKm: Double? = null,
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
    /** v2. Temperatura del ATF (DID 1E1C); null si el carro no la entrega. */
    val atfC: Double? = null,
    /** v2. Segundos detenido con motor encendido: acumulado de la sesion y de la detencion actual. */
    val idleTotalSec: Double? = null,
    val idleStreakSec: Double? = null,
    /** v3. Km acumulados del viaje hasta esta muestra. */
    val distanceKm: Double? = null,
    /** v5. Calidad de la lectura de voltaje (ReadingFlag): OK, ISOLATED_GLITCH, INTERMITTENT, SUSTAINED. */
    val voltageFlag: String? = null,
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

@Database(entities = [SessionEntity::class, SampleEntity::class, EventEntity::class], version = 5, exportSchema = true)
abstract class ThermoGuardDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao

    companion object {
        @Volatile private var instance: ThermoGuardDatabase? = null

        fun get(context: Context): ThermoGuardDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, ThermoGuardDatabase::class.java, "thermoguard.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .addCallback(closeOrphans)
                .build().also { instance = it }
        }

        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE samples ADD COLUMN atfC REAL")
                db.execSQL("ALTER TABLE samples ADD COLUMN idleTotalSec REAL")
                db.execSQL("ALTER TABLE samples ADD COLUMN idleStreakSec REAL")
            }
        }

        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE samples ADD COLUMN voltageFlag TEXT")
            }
        }

        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN distanceKm REAL")
                db.execSQL("ALTER TABLE samples ADD COLUMN distanceKm REAL")
            }
        }

        /**
         * v3 sumaba la diferencia entre los contadores 0131 de dos modulos (motor y caja) cuando se
         * alternaban sus respuestas. Sin cambio de esquema: se recalculan los km de cada viaje con la
         * velocidad guardada y se corrigen los que quedaron por encima de ese valor.
         */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                val sessions = mutableListOf<Pair<Long, Double>>()
                db.query("SELECT id, distanceKm FROM sessions WHERE distanceKm IS NOT NULL").use { c ->
                    while (c.moveToNext()) sessions += c.getLong(0) to c.getDouble(1)
                }
                for ((id, stored) in sessions) {
                    val ids = mutableListOf<Long>()
                    val points = mutableListOf<Pair<Long, Double?>>()
                    db.query("SELECT id, timestamp, speedKmh FROM samples WHERE sessionId = ? ORDER BY timestamp", arrayOf<Any>(id)).use { c ->
                        while (c.moveToNext()) {
                            ids += c.getLong(0)
                            points += c.getLong(1) to (if (c.isNull(2)) null else c.getDouble(2))
                        }
                    }
                    val cumulative = integrateSpeed(points)
                    val total = cumulative.lastOrNull() ?: 0.0
                    if (stored <= total + 1) continue
                    db.execSQL("UPDATE sessions SET distanceKm = ? WHERE id = ?", arrayOf<Any>(total, id))
                    ids.forEachIndexed { i, sid -> db.execSQL("UPDATE samples SET distanceKm = ? WHERE id = ?", arrayOf<Any>(cumulative[i], sid)) }
                }
            }
        }

        /** Km acumulados por muestra (trapecios); un hueco de mas de 6 s o una velocidad nula no suman. */
        fun integrateSpeed(points: List<Pair<Long, Double?>>): List<Double> {
            var km = 0.0
            return points.mapIndexed { i, (t, v) ->
                val prev = points.getOrNull(i - 1)
                val pv = prev?.second
                if (prev != null && v != null && pv != null && t - prev.first in 1..6_000L) km += (pv + v) / 2 * (t - prev.first) / 3_600_000.0
                km
            }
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
                      disconnectCount = (SELECT COUNT(*) FROM events WHERE sessionId = sessions.id AND type = 'DISCONNECT'),
                      distanceKm = (SELECT MAX(distanceKm) FROM samples WHERE sessionId = sessions.id)
                    WHERE endedAt IS NULL
                    """.trimIndent()
                )
            }
        }
    }
}
