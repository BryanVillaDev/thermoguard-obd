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
    /**
     * v5. Estado electrico de la fila. Hasta v6 era la calidad de una sola fuente (OK, ISOLATED_GLITCH, INTERMITTENT,
     * SUSTAINED) y ya no se escribe; desde v7 es ElectricalFlag, combinando ECU, ATRV, su discrepancia y la comunicacion.
     */
    val voltageFlag: String? = null,
    /** v6. Analisis termico: contexto de conduccion, tendencias robustas, recuperacion e inferencia del ventilador. */
    val drivingContext: String? = null,
    val engineRunning: Boolean? = null,
    val trend30: Double? = null,
    val trend60: Double? = null,
    /** Se completa al cerrar la recuperacion que contiene esta muestra. */
    val recoveryType: String? = null,
    val fanCycleInferred: Boolean? = null,
    val fanEvidence: String? = null,
    /** v6. Orden de la PCM al ventilador (DID 03B9, experimental, sin validar); desde v8 se llena si la PCM responde. Valor original, sin tope. */
    val fanDutyPct: Double? = null,
    val predicted60: Double? = null,
    val thermalAnomaly: Boolean? = null,
    /** v7. Cada fuente por separado, con su respuesta original y su momento de adquisicion (epoch ms). */
    val voltageAtrvRaw: String? = null,
    val voltageAtrvV: Double? = null,
    val voltageAtrvAt: Long? = null,
    val voltageEcuV: Double? = null,
    val voltageEcuAt: Long? = null,
    /** ECU menos ATRV, solo con lecturas cercanas en el tiempo. */
    val voltageDeltaV: Double? = null,
    /** De donde sale voltageV (VoltageSource.csv) y la antiguedad de esa lectura: una fila puede repetir la muestra anterior. */
    val voltageSource: String? = null,
    val voltageAgeMs: Long? = null,
    val voltageSampleId: Long? = null,
    /** Evento electrico vigente (ElectricalEventEntity.eventNo de la misma sesion). */
    val electricalEventId: Long? = null,
    /** v8. Respuesta original de 2203B9 y antiguedad de esa lectura en la fila (una fila puede repetir la anterior). */
    val fanDutyRawHex: String? = null,
    val fanDutyAgeMs: Long? = null,
    /** v8. Byte A de 22099B (0 o 1) y su respuesta original. Experimental, sin validar. */
    val acState: Int? = null,
    val acStateRawHex: String? = null,
    /** v8. GEN_V (16E9) y GEN_FC (16E8) de la PCM, solo si la lectura es reciente. */
    val genVPcm: Double? = null,
    val genFcPct: Double? = null,
    /** v8. Grupo de eventos que ocurrieron juntos (CorrelationGroup.id de la sesion). */
    val correlationEventId: Long? = null,
    /** v9. Trama original y antiguedad de GEN_V, GEN_FC y AC_STATE en la fila. */
    val genVRawHex: String? = null,
    val genVAgeMs: Long? = null,
    val genFcRawHex: String? = null,
    val genFcAgeMs: Long? = null,
    val acStateAgeMs: Long? = null,
    /**
     * v10. Antiguedad del ECT, PIDs estandar a 10 s, rafaga vigente, marcas del usuario (una fila propia por marca,
     * con su hora), estado manual vigente (A/C, caja, luces), GPS e inclinacion del telefono. distanceKm pasa a ser la
     * del GPS (null sin GPS) y la de OBD queda en distanceObdKm.
     */
    val ectAgeMs: Long? = null,
    val iatC: Double? = null,
    val mafGs: Double? = null,
    val mapKpa: Double? = null,
    val timingDeg: Double? = null,
    val stftPct: Double? = null,
    val ltftPct: Double? = null,
    val runTimeS: Double? = null,
    val ambientC: Double? = null,
    val baroKpa: Double? = null,
    val oilC: Double? = null,
    val burstEventId: Long? = null,
    val markType: String? = null,
    val markValue: String? = null,
    val markNote: String? = null,
    val acManual: String? = null,
    val gearManual: String? = null,
    val lightsManual: String? = null,
    val gpsSpeedKmh: Double? = null,
    val gpsAltitudeM: Double? = null,
    val gpsSlopePct: Double? = null,
    val distanceObdKm: Double? = null,
    val pitchDeg: Double? = null,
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

/** v6. Recuperaciones termicas y anomalias en ralenti, con inicio y fin. */
@Entity(
    tableName = "thermal_events",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class ThermalEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val startedAt: Long,
    val endedAt: Long,
    /** RecoveryType o IDLE_ANOMALY. */
    val type: String,
    val startC: Double?,
    val peakC: Double?,
    val minC: Double?,
    val dropC: Double?,
    val durationSec: Double,
    val coolRateCPerMin: Double?,
    val avgSpeedKmh: Double?,
    val avgRpm: Double?,
    val avgLoadPct: Double?,
    val loadRangePct: Double?,
    val context: String?,
    val quality: String?,
    val fanEvidence: String?,
)

/** v7. Evento electrico inmutable: el mismo que muestra la alerta y que citan las filas del CSV. */
@Entity(
    tableName = "electrical_events",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class ElectricalEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    /** electrical_event_id del CSV: correlativo dentro de la sesion. */
    val eventNo: Long,
    val at: Long,
    /** ElectricalEventType, ElectricalCategory y ElectricalSeverity. */
    val type: String,
    val category: String,
    val severity: String,
    val source: String?,
    val sampleId: Long?,
    val raw: String?,
    val valueV: Double?,
    val otherV: Double?,
    val deltaV: Double?,
    val engineState: String,
    val rpm: Double?,
    val speedKmh: Double?,
    val coolantC: Double?,
    val drivingContext: String?,
    val independentCount: Int,
    val message: String,
)

/** v6. Observaciones del aprendizaje termico (solo sesiones reales). */
@Entity(
    tableName = "thermal_observations",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class ThermalObservationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val at: Long,
    val kind: String,
    val context: String?,
    val value: Double,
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

    /** Deshacer una marca: borra solo su fila propia (las filas periodicas no llevan markType). */
    @Query("DELETE FROM samples WHERE sessionId = :sessionId AND timestamp = :timestamp AND markType = :markType")
    suspend fun deleteMarkSample(sessionId: Long, timestamp: Long, markType: String)
    @Query("SELECT * FROM samples WHERE sessionId = :id ORDER BY timestamp") suspend fun samples(id: Long): List<SampleEntity>

    @Insert suspend fun insertEvent(e: EventEntity)
    @Query("SELECT * FROM events WHERE sessionId = :id ORDER BY timestamp") suspend fun events(id: Long): List<EventEntity>
    @Query("SELECT COUNT(*) FROM events WHERE sessionId = :id AND type = :type") suspend fun countEvents(id: Long, type: String): Int

    @Insert suspend fun insertThermalEvent(e: ThermalEventEntity)
    @Query("SELECT * FROM thermal_events WHERE sessionId = :id ORDER BY startedAt") suspend fun thermalEvents(id: Long): List<ThermalEventEntity>
    @Query("SELECT * FROM thermal_events WHERE sessionId IN (:ids) ORDER BY startedAt") suspend fun thermalEventsOf(ids: List<Long>): List<ThermalEventEntity>

    /** Marca las muestras de una recuperacion ya cerrada (la clasificacion se conoce al final). */
    @Query("UPDATE samples SET recoveryType = :type, fanCycleInferred = :fan, fanEvidence = :evidence WHERE sessionId = :id AND timestamp BETWEEN :from AND :to")
    suspend fun tagRecovery(id: Long, from: Long, to: Long, type: String, fan: Boolean, evidence: String?)

    @Insert suspend fun insertElectricalEvent(e: ElectricalEventEntity)
    @Query("SELECT * FROM electrical_events WHERE sessionId = :id ORDER BY at") suspend fun electricalEvents(id: Long): List<ElectricalEventEntity>

    @Insert suspend fun insertObservations(o: List<ThermalObservationEntity>)
    @Query("SELECT o.* FROM thermal_observations o JOIN sessions s ON s.id = o.sessionId WHERE s.simulated = 0")
    suspend fun observations(): List<ThermalObservationEntity>

    /** Resumen por contexto para comparar viajes: minutos y mediana aproximada (promedio) del refrigerante. */
    @Query("SELECT drivingContext AS context, COUNT(*) AS samples, AVG(coolantC) AS avgC, MAX(coolantC) AS maxC FROM samples WHERE sessionId = :id AND drivingContext IS NOT NULL AND coolantC IS NOT NULL GROUP BY drivingContext")
    suspend fun contextSummary(id: Long): List<ContextSummary>
}

data class ContextSummary(val context: String, val samples: Int, val avgC: Double?, val maxC: Double?)

@Database(
    entities = [SessionEntity::class, SampleEntity::class, EventEntity::class, ThermalEventEntity::class, ThermalObservationEntity::class, ElectricalEventEntity::class],
    version = 10, exportSchema = true,
)
abstract class ThermoGuardDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao

    companion object {
        @Volatile private var instance: ThermoGuardDatabase? = null

        fun get(context: Context): ThermoGuardDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, ThermoGuardDatabase::class.java, "thermoguard.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                .addCallback(closeOrphans)
                .build().also { instance = it }
        }

        /** Solo agrega columnas y tablas: el historial anterior queda intacto (columnas nuevas en null). */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                listOf(
                    "drivingContext TEXT", "engineRunning INTEGER", "trend30 REAL", "trend60 REAL", "recoveryType TEXT",
                    "fanCycleInferred INTEGER", "fanEvidence TEXT", "fanDutyPct REAL", "predicted60 REAL", "thermalAnomaly INTEGER",
                ).forEach { db.execSQL("ALTER TABLE samples ADD COLUMN $it") }
                db.execSQL(CREATE_THERMAL_EVENTS)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_thermal_events_sessionId` ON `thermal_events` (`sessionId`)")
                db.execSQL(CREATE_THERMAL_OBSERVATIONS)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_thermal_observations_sessionId` ON `thermal_observations` (`sessionId`)")
            }
        }

        /** Solo agrega columnas y una tabla: no toca el historial (las sesiones anteriores quedan con null). */
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                listOf(
                    "voltageAtrvRaw TEXT", "voltageAtrvV REAL", "voltageAtrvAt INTEGER", "voltageEcuV REAL", "voltageEcuAt INTEGER",
                    "voltageDeltaV REAL", "voltageSource TEXT", "voltageAgeMs INTEGER", "voltageSampleId INTEGER", "electricalEventId INTEGER",
                ).forEach { db.execSQL("ALTER TABLE samples ADD COLUMN $it") }
                db.execSQL(CREATE_ELECTRICAL_EVENTS)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_electrical_events_sessionId` ON `electrical_events` (`sessionId`)")
            }
        }

        /** Columnas de v8: lecturas experimentales por muestra. Solo agrega (null en el historial anterior). */
        val V8_SAMPLE_COLUMNS = listOf(
            "fanDutyRawHex TEXT", "fanDutyAgeMs INTEGER", "acState INTEGER", "acStateRawHex TEXT",
            "genVPcm REAL", "genFcPct REAL", "correlationEventId INTEGER",
        )

        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                V8_SAMPLE_COLUMNS.forEach { db.execSQL("ALTER TABLE samples ADD COLUMN $it") }
            }
        }

        /** Columnas de v9: trama y antiguedad de GEN_V, GEN_FC y AC_STATE. Solo agrega. */
        val V9_SAMPLE_COLUMNS = listOf("genVRawHex TEXT", "genVAgeMs INTEGER", "genFcRawHex TEXT", "genFcAgeMs INTEGER", "acStateAgeMs INTEGER")

        /** Columnas de v10 (ver SampleEntity). Solo agrega: el historial queda intacto, con null. */
        val V10_SAMPLE_COLUMNS = listOf("ectAgeMs INTEGER", "iatC REAL", "mafGs REAL", "mapKpa REAL", "timingDeg REAL", "stftPct REAL", "ltftPct REAL", "runTimeS REAL", "ambientC REAL", "baroKpa REAL", "oilC REAL", "burstEventId INTEGER", "markType TEXT", "markValue TEXT", "markNote TEXT", "acManual TEXT", "gearManual TEXT", "lightsManual TEXT", "gpsSpeedKmh REAL", "gpsAltitudeM REAL", "gpsSlopePct REAL", "distanceObdKm REAL", "pitchDeg REAL")

        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                V10_SAMPLE_COLUMNS.forEach { db.execSQL("ALTER TABLE samples ADD COLUMN $it") }
            }
        }

        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                V9_SAMPLE_COLUMNS.forEach { db.execSQL("ALTER TABLE samples ADD COLUMN $it") }
            }
        }

        private const val CREATE_ELECTRICAL_EVENTS = "CREATE TABLE IF NOT EXISTS `electrical_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` INTEGER NOT NULL, `eventNo` INTEGER NOT NULL, `at` INTEGER NOT NULL, `type` TEXT NOT NULL, `category` TEXT NOT NULL, `severity` TEXT NOT NULL, `source` TEXT, `sampleId` INTEGER, `raw` TEXT, `valueV` REAL, `otherV` REAL, `deltaV` REAL, `engineState` TEXT NOT NULL, `rpm` REAL, `speedKmh` REAL, `coolantC` REAL, `drivingContext` TEXT, `independentCount` INTEGER NOT NULL, `message` TEXT NOT NULL, FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"

        private const val CREATE_THERMAL_EVENTS = "CREATE TABLE IF NOT EXISTS `thermal_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` INTEGER NOT NULL, `startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, `type` TEXT NOT NULL, `startC` REAL, `peakC` REAL, `minC` REAL, `dropC` REAL, `durationSec` REAL NOT NULL, `coolRateCPerMin` REAL, `avgSpeedKmh` REAL, `avgRpm` REAL, `avgLoadPct` REAL, `loadRangePct` REAL, `context` TEXT, `quality` TEXT, `fanEvidence` TEXT, FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        private const val CREATE_THERMAL_OBSERVATIONS = "CREATE TABLE IF NOT EXISTS `thermal_observations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` INTEGER NOT NULL, `at` INTEGER NOT NULL, `kind` TEXT NOT NULL, `context` TEXT, `value` REAL NOT NULL, FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"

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
