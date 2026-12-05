package com.thermoguard.taller

import com.thermoguard.obd.core.obd.Diagnostics
import com.thermoguard.obd.core.obd.DtcCatalog
import com.thermoguard.obd.core.obd.ScanDiff
import com.thermoguard.obd.core.obd.ScanResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Informe en texto plano para compartir (el PDF llega en un paso posterior de la spec). */
object OrderReport {

    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun date(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(ms).atZone(zone).format(dateFmt)

    fun dtcLine(code: String) = code + (DtcCatalog.describe(code)?.let { ": $it" } ?: ": descripción del fabricante (no incluida)")

    fun text(o: WorkOrder, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        appendLine("ORDEN ${o.number.ifBlank { "(sin número)" }}  ·  ${date(o.createdAt, zone)}")
        if (o.technician.isNotBlank()) appendLine("Técnico: ${o.technician}")
        val vin = o.vin.ifBlank { o.after?.vin ?: o.before?.vin.orEmpty() }
        if (vin.isNotBlank()) {
            val year = Diagnostics.vinModelYear(vin, java.time.Year.now(zone).value)
            appendLine("VIN: $vin" + (year?.let { " (modelo $it)" } ?: ""))
        }
        if (o.plate.isNotBlank()) appendLine("Placa: ${o.plate}")
        if (o.odometerKm.isNotBlank()) appendLine("Kilometraje: ${o.odometerKm} km")
        if (o.complaint.isNotBlank()) appendLine("Queja del cliente: ${o.complaint}")
        o.before?.let { appendLine(); append(scan("ESCANEO PREVIO", it, zone)) }
        o.after?.let { appendLine(); append(scan("ESCANEO POSTERIOR", it, zone)) }
        if (o.before != null && o.after != null) { appendLine(); append(diff(ScanDiff.of(o.before, o.after))) }
        appendLine()
        appendLine("Este informe registra datos leídos del vehículo en modo de solo lectura; no certifica su estado.")
    }

    fun scan(title: String, s: ScanResult, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        appendLine("$title  ·  ${date(s.at, zone)}")
        s.readiness?.let { r ->
            appendLine("MIL (testigo): ${if (r.milOn) "ENCENDIDA" else "apagada"}  ·  códigos según la ECU: ${r.dtcCount}")
        }
        section("Códigos almacenados", s.stored)
        section("Códigos pendientes", s.pending)
        s.permanent?.let { section("Códigos permanentes", it) } ?: appendLine("Códigos permanentes: no soportado")
        s.readiness?.let { r ->
            appendLine("Monitores de readiness:")
            r.monitors.forEach { appendLine("  ${if (it.complete) "Completo  " else "INCOMPLETO"}  ${it.name}") }
        } ?: appendLine("Readiness: no soportado")
        s.freezeFrame?.let { f ->
            appendLine("Freeze frame" + (f.dtc?.let { " (lo guardó $it)" } ?: "") + ":")
            f.values.forEach { appendLine("  ${it.name}: ${it.value}") }
        } ?: appendLine("Freeze frame: sin datos")
        s.mode06?.let { l ->
            val failing = l.filterNot { it.passed }
            appendLine("Pruebas de monitores (modo 06): ${l.size}, fuera de límite: ${failing.size}")
            failing.forEach { appendLine("  FUERA  ${it.midName} (prueba ${"%02X".format(it.tid)}): ${it.value}, límite ${it.min} a ${it.max}") }
        } ?: appendLine("Modo 06: no soportado")
        s.notes.forEach { appendLine("Nota: $it") }
    }

    fun diff(d: ScanDiff): String = buildString {
        appendLine("CAMBIOS ENTRE ESCANEOS")
        if (d.isEmpty) { appendLine("Sin cambios."); return@buildString }
        d.newCodes.forEach { appendLine("  Código nuevo: ${dtcLine(it)}") }
        d.clearedCodes.forEach { appendLine("  Ya no aparece: ${dtcLine(it)}") }
        d.monitorsCompleted.forEach { appendLine("  Monitor completado: $it") }
        d.monitorsNowIncomplete.forEach { appendLine("  Monitor que quedó incompleto: $it") }
        d.testsNowPassing.forEach { appendLine("  Prueba que ahora pasa: ${it.midName}") }
        d.testsNowFailing.forEach { appendLine("  Prueba que ahora falla: ${it.midName}") }
    }

    private fun StringBuilder.section(title: String, codes: List<String>) {
        if (codes.isEmpty()) appendLine("$title: ninguno")
        else { appendLine("$title:"); codes.forEach { appendLine("  ${dtcLine(it)}") } }
    }
}
