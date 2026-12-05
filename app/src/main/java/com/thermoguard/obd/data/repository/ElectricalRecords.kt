package com.thermoguard.obd.data.repository

import com.thermoguard.obd.core.electrical.ElectricalEvent
import com.thermoguard.obd.core.electrical.ElectricalRow
import com.thermoguard.obd.data.database.ElectricalEventEntity
import com.thermoguard.obd.data.database.SampleEntity

/** El evento se persiste tal cual: su id es el electrical_event_id que citan la alerta y el CSV. */
fun ElectricalEvent.toEntity(sessionId: Long) = ElectricalEventEntity(
    sessionId = sessionId, eventNo = id, at = at, type = type.name, category = category.name, severity = severity.name,
    source = source?.csv, sampleId = sampleId, raw = raw, valueV = valueV, otherV = otherV, deltaV = deltaV,
    engineState = engineState.name, rpm = vehicle.rpm, speedKmh = vehicle.speedKmh, coolantC = vehicle.coolantC,
    drivingContext = vehicle.drivingContext?.name, independentCount = independentCount, message = message,
)

/** Columnas electricas de la fila; `voltageV` siempre con su fuente al lado. */
fun SampleEntity.withElectrical(r: ElectricalRow) = copy(
    voltageV = r.voltageV, voltageFlag = r.flag.name,
    voltageAtrvRaw = r.atrvRaw, voltageAtrvV = r.atrvV, voltageAtrvAt = r.atrvAt,
    voltageEcuV = r.ecuV, voltageEcuAt = r.ecuAt, voltageDeltaV = r.deltaV,
    voltageSource = r.source?.csv, voltageAgeMs = r.ageMs, voltageSampleId = r.sampleId, electricalEventId = r.eventId,
)
