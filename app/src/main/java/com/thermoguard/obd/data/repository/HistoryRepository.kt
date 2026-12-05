package com.thermoguard.obd.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.thermoguard.obd.data.database.EventEntity
import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.database.SessionDao
import com.thermoguard.obd.data.database.SessionEntity
import com.thermoguard.obd.data.database.ThermoGuardDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Incremento termico con el vehiculo detenido y el motor encendido. */
data class IdleEpisode(val startTs: Long, val endTs: Long, val startC: Double, val endC: Double, val maxC: Double)

private const val IDLE_SPEED_KMH = 5.0
private const val IDLE_MIN_RPM = 300.0
private const val IDLE_MIN_MS = 30_000L
private const val IDLE_MIN_RISE_C = 2.0

/** Un hueco mayor (desconexion) corta el tramo: no se asume detencion sin datos. */
private const val MAX_GAP_MS = 15_000L

/**
 * Tramos con velocidad <= 5 km/h (y RPM > 300 si hay dato) de al menos 30 s en los que el
 * refrigerante subio >= 2 C sobre el valor inicial. Velocidad nula no cuenta como detenido.
 */
fun findIdleHeatEpisodes(samples: List<SampleEntity>): List<IdleEpisode> {
    val out = mutableListOf<IdleEpisode>()
    val run = mutableListOf<SampleEntity>()

    fun flush() {
        if (run.size >= 2 && run.last().timestamp - run.first().timestamp >= IDLE_MIN_MS) {
            val temps = run.mapNotNull { it.coolantC }
            if (temps.isNotEmpty()) {
                val start = temps.first()
                val max = temps.max()
                if (max - start >= IDLE_MIN_RISE_C) {
                    out += IdleEpisode(run.first().timestamp, run.last().timestamp, start, temps.last(), max)
                }
            }
        }
        run.clear()
    }

    for (s in samples.sortedBy { it.timestamp }) {
        val speed = s.speedKmh
        val idle = speed != null && speed <= IDLE_SPEED_KMH && (s.rpm == null || s.rpm > IDLE_MIN_RPM)
        if (!idle || (run.isNotEmpty() && s.timestamp - run.last().timestamp > MAX_GAP_MS)) flush()
        if (idle) run += s
    }
    flush()
    return out
}

data class TripComparison(
    val session: SessionEntity,
    val highLoadC: Double?,
    val highLoadMaxC: Double?,
    val normalC: Double?,
    val trafficC: Double?,
    val idleC: Double?,
    val idleFanRecoveries: Int,
    val avgIdleRecoverySec: Double?,
    val passiveRecoveries: Int,
    val anomalies: Int,
)

class HistoryRepository(private val dao: SessionDao) {

    fun sessions(): Flow<List<SessionEntity>> = dao.observeAll()

    fun session(id: Long): Flow<SessionEntity?> = dao.observe(id)

    suspend fun samples(id: Long): List<SampleEntity> = withContext(Dispatchers.IO) { dao.samples(id) }

    suspend fun events(id: Long): List<EventEntity> = withContext(Dispatchers.IO) { dao.events(id) }

    suspend fun thermalEvents(id: Long): List<com.thermoguard.obd.data.database.ThermalEventEntity> =
        withContext(Dispatchers.IO) { dao.thermalEvents(id) }

    suspend fun electricalEvents(id: Long): List<com.thermoguard.obd.data.database.ElectricalEventEntity> =
        withContext(Dispatchers.IO) { dao.electricalEvents(id) }

    suspend fun contextSummary(id: Long): List<com.thermoguard.obd.data.database.ContextSummary> =
        withContext(Dispatchers.IO) { dao.contextSummary(id) }

    /** Fila de comparacion entre viajes: temperatura media por contexto y recuperaciones en ralenti. */
    suspend fun comparison(sessions: List<SessionEntity>): List<TripComparison> = withContext(Dispatchers.IO) {
        sessions.mapNotNull { s ->
            val ctx = dao.contextSummary(s.id).associateBy { it.context }
            if (ctx.isEmpty()) return@mapNotNull null
            val ev = dao.thermalEvents(s.id)
            val fan = ev.filter { it.type == "PROBABLE_FAN_COOLING" }
            TripComparison(
                session = s,
                highLoadC = ctx["HIGH_LOAD_DRIVING"]?.avgC,
                highLoadMaxC = ctx["HIGH_LOAD_DRIVING"]?.maxC,
                normalC = listOfNotNull(ctx["NORMAL_DRIVING"], ctx["LOW_LOAD_DRIVING"]).let { l ->
                    val n = l.sumOf { it.samples }
                    if (n == 0) null else l.sumOf { (it.avgC ?: 0.0) * it.samples } / n
                },
                trafficC = ctx["STOP_AND_GO"]?.avgC,
                idleC = ctx["STATIONARY_IDLE"]?.avgC,
                idleFanRecoveries = fan.size,
                avgIdleRecoverySec = fan.takeIf { it.isNotEmpty() }?.map { it.durationSec }?.average(),
                passiveRecoveries = ev.count { it.type == "PASSIVE_COOLING" },
                anomalies = ev.count { it.type == "IDLE_ANOMALY" },
            )
        }
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) { dao.delete(id) }

    /** Escribe cacheDir/exports/<nombre>.csv y devuelve un uri de FileProvider para compartir. */
    suspend fun exportToCacheFile(context: Context, sessionId: Long): Uri = withContext(Dispatchers.IO) {
        val session = dao.get(sessionId) ?: throw IOException("Sesión no encontrada")
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, csvFileName(session))
        file.writeText(CsvExporter.toCsv(dao.samples(sessionId)))
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }

    /** Destino elegido con el Storage Access Framework (CreateDocument). */
    suspend fun writeCsvTo(context: Context, sessionId: Long, uri: Uri) = withContext(Dispatchers.IO) {
        val csv = CsvExporter.toCsv(dao.samples(sessionId))
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No se pudo abrir el destino")
        stream.bufferedWriter().use { it.write(csv) }
    }

    companion object {
        fun from(context: Context) = HistoryRepository(ThermoGuardDatabase.get(context).sessions())

        private val fileStamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")

        /** Las sesiones simuladas llevan "SIM" en el nombre para no confundirlas con reales. */
        fun csvFileName(session: SessionEntity): String {
            val stamp = Instant.ofEpochMilli(session.startedAt).atZone(ZoneId.systemDefault()).format(fileStamp)
            return "thermoguard_${if (session.simulated) "SIM" else "real"}_$stamp.csv"
        }
    }
}
