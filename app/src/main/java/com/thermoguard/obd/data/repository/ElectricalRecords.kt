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

/**
 * Columnas experimentales de la fila (v8 y v9): el valor original de la PCM con su trama y su antiguedad. Pasado
 * [com.thermoguard.obd.core.fan.FanDemand.STALE_MS] la celda queda vacia: nunca un valor viejo como medicion nueva.
 */
fun SampleEntity.withExperimental(e: com.thermoguard.obd.core.fan.ExperimentalSnapshot, now: Long, correlationId: Long?): SampleEntity {
    val stale = com.thermoguard.obd.core.fan.FanDemand.STALE_MS
    fun age(at: Long?) = at?.let { now - it }?.takeIf { it in 0..stale }
    val fanAge = age(e.fanAt)
    val acAge = age(e.acAt)
    val genVAge = age(e.genVAt)
    val genFcAge = age(e.genFcAt)
    return copy(
        fanDutyPct = e.fanPct.takeIf { fanAge != null }, fanDutyRawHex = e.fanRaw.takeIf { fanAge != null }, fanDutyAgeMs = fanAge,
        // 00 y 01 son la interpretacion experimental; otro valor queda vacio (desconocido) con la trama completa.
        acState = e.acValue?.takeIf { acAge != null && (it == 0.0 || it == 1.0) }?.toInt(),
        acStateRawHex = e.acRaw.takeIf { acAge != null }, acStateAgeMs = acAge,
        genVPcm = e.genV.takeIf { genVAge != null }, genVRawHex = e.genVRaw.takeIf { genVAge != null }, genVAgeMs = genVAge,
        genFcPct = e.genFcPct.takeIf { genFcAge != null }, genFcRawHex = e.genFcRaw.takeIf { genFcAge != null }, genFcAgeMs = genFcAge,
        correlationEventId = correlationId,
    )
}

/** v10: GPS e inclinacion del telefono, solo si la lectura tiene menos de 5 s. La distancia del CSV es la del GPS. */
fun SampleEntity.withSensors(s: com.thermoguard.obd.data.repository.PhoneSensorsInfo, now: Long): SampleEntity {
    val gpsFresh = s.gpsAt?.let { now - it <= 5_000 } == true
    val pitchFresh = s.pitchAt?.let { now - it <= 5_000 } == true
    return copy(
        gpsSpeedKmh = s.gpsSpeedKmh?.takeIf { gpsFresh },
        gpsAltitudeM = s.altitudeM?.takeIf { gpsFresh },
        gpsSlopePct = s.slopePct?.takeIf { gpsFresh },
        distanceKm = s.gpsDistanceKm,
        pitchDeg = s.pitchDeg?.takeIf { pitchFresh && s.pitchSigned },
    )
}

/** v10: estado manual vigente en todas las filas y, en la fila propia de una marca, su tipo, valor y nota. */
fun SampleEntity.withRoute(route: com.thermoguard.obd.core.route.RouteState, mark: com.thermoguard.obd.core.route.Mark? = null) = copy(
    markType = mark?.type?.csv,
    markValue = mark?.value,
    markNote = mark?.note,
    acManual = route.ac,
    gearManual = route.gear,
    lightsManual = route.lights,
)
