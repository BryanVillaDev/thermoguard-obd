package com.thermoguard.obd.data.repository

import com.thermoguard.obd.core.thermal.ThermalStatus
import com.thermoguard.obd.data.database.ElectricalEventEntity
import com.thermoguard.obd.data.database.EventEntity
import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.database.SessionDao
import com.thermoguard.obd.data.database.SessionEntity
import com.thermoguard.obd.data.database.ThermalEventEntity
import com.thermoguard.obd.data.database.ThermalObservationEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Persiste la sesion sin bloquear el sondeo: las escrituras van por un canal a una corrutina
 * de IO. Si el canal se llena se descartan muestras (nunca se frena la lectura del refrigerante).
 */
class SessionRecorder(private val dao: SessionDao, scope: CoroutineScope) {

    private sealed interface Op {
        data class SampleOp(val s: SampleEntity) : Op
        data class EventOp(val e: EventEntity) : Op
        /** [tagFan]: marcar las muestras del intervalo con el tipo de recuperacion (null = no marcar). */
        data class ThermalOp(val e: ThermalEventEntity, val tag: Boolean, val fan: Boolean) : Op
        data class ObservationsOp(val o: List<ThermalObservationEntity>) : Op
        data class ElectricalOp(val e: ElectricalEventEntity) : Op
        data class UndoMarkOp(val sessionId: Long, val at: Long, val type: String) : Op
    }

    private val ops = Channel<Op>(capacity = 512)
    private val pending = mutableListOf<SampleEntity>()

    private val job = scope.launch {
            for (op in ops) {
                try {
                    when (op) {
                        is Op.SampleOp -> {
                            pending += op.s
                            if (pending.size >= 5) flushSamples()
                        }
                        is Op.EventOp -> { flushSamples(); dao.insertEvent(op.e) }
                        is Op.ThermalOp -> {
                            flushSamples()
                            dao.insertThermalEvent(op.e)
                            if (op.tag) dao.tagRecovery(op.e.sessionId, op.e.startedAt, op.e.endedAt, op.e.type, op.fan, op.e.fanEvidence)
                        }
                        is Op.ObservationsOp -> dao.insertObservations(op.o)
                        is Op.ElectricalOp -> { flushSamples(); dao.insertElectricalEvent(op.e) }
                        is Op.UndoMarkOp -> { flushSamples(); dao.deleteMarkSample(op.sessionId, op.at, op.type) }
                    }
                } catch (_: Exception) {
                    // Un fallo de disco no debe tumbar la monitorizacion.
                }
            }
            try { flushSamples() } catch (_: Exception) {}
        }

    private suspend fun flushSamples() {
        if (pending.isEmpty()) return
        dao.insertSamples(pending.toList())
        pending.clear()
    }

    suspend fun start(startedAt: Long, simulated: Boolean, scenario: String?, deviceName: String?): Long =
        dao.insert(SessionEntity(startedAt = startedAt, simulated = simulated, scenario = scenario, deviceName = deviceName))

    fun sample(s: SampleEntity) { ops.trySend(Op.SampleOp(s)) }

    fun event(sessionId: Long, timestamp: Long, type: String, message: String, coolantC: Double?) {
        ops.trySend(Op.EventOp(EventEntity(sessionId = sessionId, timestamp = timestamp, type = type, message = message, coolantC = coolantC)))
    }

    fun thermalEvent(e: ThermalEventEntity, tagSamples: Boolean, fanInferred: Boolean) {
        ops.trySend(Op.ThermalOp(e, tagSamples, fanInferred))
    }

    fun electricalEvent(e: ElectricalEventEntity) { ops.trySend(Op.ElectricalOp(e)) }

    fun undoMark(sessionId: Long, at: Long, type: String) { ops.trySend(Op.UndoMarkOp(sessionId, at, type)) }

    fun observations(o: List<ThermalObservationEntity>) { if (o.isNotEmpty()) ops.trySend(Op.ObservationsOp(o)) }

    /** Cierra la sesion con el resumen del motor termico. Vacia la cola antes de resumir. */
    suspend fun finish(sessionId: Long, endedAt: Long, thermal: ThermalStatus, distanceKm: Double) {
        ops.close()
        job.join()
        val s = dao.get(sessionId) ?: return
        dao.update(
            s.copy(
                endedAt = endedAt,
                maxCoolantC = thermal.maxC,
                avgCoolantC = thermal.avgC,
                warningCount = dao.countEvents(sessionId, "WARNING") + dao.countEvents(sessionId, "IDLE_ANOMALY") + dao.countEvents(sessionId, "RAPID_RISE"),
                criticalCount = dao.countEvents(sessionId, "CRITICAL"),
                secondsAbove105 = thermal.secondsAboveWarning,
                secondsIdleEngineOn = thermal.secondsIdleEngineOn,
                disconnectCount = dao.countEvents(sessionId, "DISCONNECT"),
                distanceKm = distanceKm,
            )
        )
    }
}
