package com.thermoguard.obd.core.obd.lab

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Evidencia del laboratorio en CSV y JSON. Dato ausente = campo vacio (CSV) o null (JSON), nunca inventado.
 * Todo texto pasa por [VinMask]: la app no pide el VIN (0902 no esta en la lista blanca), pero una nota
 * escrita a mano podria traerlo.
 */
object LabExport {

    const val CSV_HEADER = "timestamp,adapter_id,protocol,ecu_calibration,request_header,response_header,command,raw_response," +
        "payload_hex,decoded_candidate_value,candidate_formula,validation_status,coolant_temp_c,rpm,speed_kmh,engine_load_pct," +
        "voltage_ecu_v,voltage_atrv_v,manual_observation"

    fun csv(s: LabState, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        val id = s.identification
        val adapter = id?.adapter
        val protocol = id?.let { listOfNotNull(it.protocol, it.protocolNumber?.let { n -> "($n)" }).joinToString(" ").ifEmpty { null } }
        val calibration = id?.calibration?.get(LabEcu.PCM.responseHeader) ?: id?.calibration?.values?.firstOrNull()
        append(CSV_HEADER).append('\n')
        data class Line(val at: Long, val cells: List<String?>)
        val lines = mutableListOf<Line>()
        fun common(at: Long, req: String?, resp: String?, cmd: String?, raw: String?, payload: String?, value: String?, formula: String?,
                   status: String?, b: BaseSample, obs: String?) =
            Line(at, listOf(ts(at, zone), adapter, protocol, calibration, req, resp, cmd, raw, payload, value, formula, status,
                num(b.coolantC, 1), num(b.rpm, 0), num(b.speedKmh, 0), num(b.loadPct, 1), num(b.ecuV, 3), num(b.atrvV, 2), obs))
        for (e in s.evidence) {
            val c = MazdaLabCatalog.byKey[e.key]
            val signals = c?.signals.orEmpty()
            if (signals.isEmpty() || e.values.isEmpty()) {
                // Sin valor decodificado (o paso de identificacion): una fila con la trama original.
                lines += common(e.at, e.requestHeader, e.responseHeader, e.command, e.raw, e.payloadHex, null,
                    signals.joinToString(" | ") { "${it.id} = ${it.formula} ${it.unit}" }.ifEmpty { null }, e.status?.name, e.base,
                    if (c == null) e.detail else null)
            } else {
                // Una fila por senal: 221103 trae FAN1_SW y FAN2_SW de la misma trama.
                for (sig in signals) lines += common(e.at, e.requestHeader, e.responseHeader, e.command, e.raw, e.payloadHex,
                    num(e.values[sig.id], 4), "${sig.id} = ${sig.formula} ${sig.unit}", e.status?.name, e.base, null)
            }
        }
        for (m in s.markers) {
            lines += common(m.at, null, null, null, null, null, null, null, null, m.base, markerText(m))
        }
        for (l in lines.sortedBy { it.at }) append(l.cells.joinToString(",") { csvText(it?.let(VinMask::mask)) }).append('\n')
    }

    fun json(s: LabState, vehicle: String, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): String {
        val id = s.identification
        val o = Json(zone)
        o.obj {
            field("generated_at", ts(now, zone))
            field("app", "ThermoGuard OBD, Mazda PID Lab")
            field("vehicle", vehicle)
            field("notice", "Parámetros experimentales NO VALIDADOS. Una respuesta positiva confirma que el módulo responde al " +
                "identificador, no su significado ni su fórmula. NO DATA no prueba incompatibilidad.")
            key("obdb_source"); obj {
                field("repo", MazdaLabCatalog.OBDB_REPO); field("commit", MazdaLabCatalog.OBDB_COMMIT); field("license", MazdaLabCatalog.OBDB_LICENSE)
            }
            key("identification"); if (id == null) raw("null") else obj {
                field("adapter_id", id.adapter); field("protocol", id.protocol); field("protocol_number", id.protocolNumber)
                field("can_11_bit", id.is11BitCan); field("can_29_bit", id.is29BitCan)
                key("responding_can_ids"); arr { id.responders.forEach { value(it) } }
                key("calibration"); map(id.calibration); key("cvn"); map(id.cvn); key("ecu_name"); map(id.ecuName)
                field("atf_header_seen", id.atfHeader)
                key("physical_addressing_honored"); raw(id.physicalAddressingHonored?.toString() ?: "null")
                if (id.physicalAddressingHonored == false) field("physical_addressing_note", PHYSICAL_HEADER_NOTE)
                key("supported_pids"); if (id.supportedPids == null) raw("null") else arr { id.supportedPids.sorted().forEach { value("01%02X".format(it)) } }
                key("steps"); arr {
                    id.entries.forEach { e -> obj { field("step", e.step.name); field("command", e.step.command); field("at", ts(e.at, zone)); field("raw_response", e.raw); field("decoded", e.decoded); field("ok", e.ok) } }
                }
            }
            key("catalog"); arr {
                MazdaLabCatalog.candidates.forEach { c ->
                    obj {
                        field("key", c.key); field("name", c.name); field("command", c.command)
                        field("request_header", c.ecu.requestHeader); field("response_header", c.ecu.responseHeader)
                        field("source", c.source); field("obdb_filter", c.obdbFilter); field("bl_evidence", c.blEvidence); field("note", c.note.ifEmpty { null })
                        field("outside_bl_generation", c.outsideBlGeneration)
                        field("ac_role", c.acRole?.name); field("ac_role_label", c.acRole?.label)
                        field("periodic_polling_allowed", c.pollable)
                        field("validation_status", s.status(c.key).name)
                        val st = s.candidates[c.key]
                        field("last_detail", st?.result?.detail); field("last_at", st?.at?.let { ts(it, zone) })
                        key("manual_validation"); s.validations[c.key]?.let { v -> obj { field("note", v.note); field("at", ts(v.at, zone)) } } ?: raw("null")
                        key("signals"); arr {
                            c.signals.forEach { g -> obj { field("id", g.id); field("label", g.label); field("position", g.position); field("formula", g.formula); field("unit", g.unit); field("min", g.min); field("max", g.max) } }
                        }
                    }
                }
            }
            key("responses"); arr {
                s.evidence.forEach { e ->
                    obj {
                        field("at", ts(e.at, zone)); field("key", e.key); field("command", e.command); field("attempt", e.attempt.toDouble())
                        field("request_header", e.requestHeader); field("response_header", e.responseHeader)
                        field("raw_response", e.raw); field("payload_hex", e.payloadHex)
                        field("validation_status", e.status?.name); field("detail", e.detail)
                        key("decoded"); obj { e.values.forEach { (k, v) -> field(k, v) } }
                        key("context"); base(e.base)
                    }
                }
            }
            // El A/C en tres cosas distintas: estado del compresor, solicitud del climatizador y observacion manual.
            key("ac_evidence"); obj {
                for ((name, role) in listOf("compressor_state" to AcRole.COMPRESSOR, "climate_request" to AcRole.REQUEST)) {
                    key(name); obj {
                        field("meaning", role.label)
                        key("candidates"); arr {
                            MazdaLabCatalog.candidates.filter { it.acRole == role }.forEach { c ->
                                obj { field("key", c.key); field("command", c.command); field("validation_status", s.status(c.key).name) }
                            }
                        }
                    }
                }
                key("manual_observation"); obj {
                    field("meaning", "Lo que el usuario vio u operó en el climatizador (marcadores), no una lectura de la PCM")
                    key("markers"); arr {
                        s.markers.filter { it.type == MarkerType.AC_ON || it.type == MarkerType.AC_OFF }.forEach { m ->
                            obj { field("at", ts(m.at, zone)); field("type", m.type.name) }
                        }
                    }
                }
            }
            key("guided_tests"); arr { s.guidedTests.forEach { guided(it, s, zone) } }
            key("correlation_events"); arr {
                s.correlations.filter { it.together }.forEach { g ->
                    obj {
                        field("correlation_event_id", g.id.toDouble()); field("start_at", ts(g.startAt, zone)); field("end_at", ts(g.endAt, zone))
                        field("text", g.text)
                        key("signals"); arr {
                            g.signals.forEach { sig ->
                                obj {
                                    field("type", sig.type.name); field("label", sig.type.label); field("at", ts(sig.at, zone)); field("detail", sig.detail)
                                    key("values"); obj { sig.values.forEach { (k, v) -> field(k, v) } }
                                    field("raw_response", sig.raw); field("pid", sig.pid)
                                    // Nunca validado solo: solo la marca manual del usuario cambia el estado.
                                    field("validation_status", sig.pid?.let { if (s.status(it) == ValidationStatus.VEHICLE_VALIDATED) "VEHICLE_VALIDATED" else "NO_VALIDADO" }
                                        ?: "NO_APLICA_PID_ESTANDAR")
                                }
                            }
                        }
                    }
                }
            }
            key("markers"); arr {
                s.markers.forEach { m ->
                    obj {
                        field("at", ts(m.at, zone)); field("type", m.type.name); field("label", m.type.label)
                        field("value", m.value); field("text", m.text)
                        key("context"); base(m.base)
                        key("experimental_values_last_10s"); obj { m.candidates.forEach { (k, v) -> field(k, v) } }
                    }
                }
            }
        }
        return o.toString()
    }

    const val PHYSICAL_HEADER_NOTE = "El adaptador no respeta la cabecera física: las consultas salen a todos los módulos y un NO DATA puede ser un rechazo silencioso."

    private fun Json.guided(t: GuidedTest, s: LabState, zone: ZoneId) = obj {
        field("started_at", ts(t.startedAt, zone)); field("ended_at", t.endedAt?.let { ts(it, zone) }); field("end_reason", t.endReason)
        field("notice", GuidedTests.WARNING + " La app no ejecuta actuadores: el climatizador lo maneja el usuario.")
        key("preconditions"); obj {
            field("park_confirmed_by_user", t.preconditions.parkConfirmed); field("parking_brake_confirmed_by_user", t.preconditions.brakeConfirmed)
            field("speed_kmh", t.preconditions.speedKmh); field("rpm", t.preconditions.rpm)
        }
        key("queried_candidates"); arr { t.keys.forEach { value(it) } }
        key("phases"); arr {
            t.phases.forEach { p -> obj { field("phase", p.phase.name); field("label", p.phase.label); field("started_at", ts(p.startedAt, zone)); field("ended_at", p.endedAt?.let { ts(it, zone) }) } }
        }
        key("summary"); arr {
            GuidedTests.summary(t).forEach { ps ->
                obj {
                    field("phase", ps.record.phase.name); field("started_at", ts(ps.record.startedAt, zone))
                    key("signals"); obj { ps.stats.forEach { (k, st) -> key(k); obj { field("n", st.n.toDouble()); field("mean", st.mean); field("min", st.min); field("max", st.max) } } }
                }
            }
        }
        key("samples"); arr {
            t.samples.forEach { x ->
                obj {
                    field("at", ts(x.at, zone)); field("phase", x.phase?.name); field("key", x.key); field("command", x.command)
                    field("raw_response", x.raw); field("payload_hex", x.payloadHex); field("validation_status", x.status.name)
                    field("manual_validation", s.validations.containsKey(x.key))
                    key("decoded"); obj { x.values.forEach { (k, v) -> field(k, v) } }
                    key("context"); base(x.base)
                }
            }
        }
    }

    private fun markerText(m: LabMarker) = buildString {
        append(m.type.label)
        m.value?.let { append(": ").append(num(it, 3)) }
        m.text?.let { append(": ").append(it) }
    }

    fun ts(ms: Long, zone: ZoneId): String = Instant.ofEpochMilli(ms).atZone(zone).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun num(v: Double?, decimals: Int): String? = if (v == null || v.isNaN()) null else String.format(Locale.US, "%.${decimals}f", v)

    /** Las respuestas originales traen CR: se citan para que el CSV las conserve tal cual. */
    private fun csvText(v: String?): String = when {
        v == null -> ""
        v.any { it == ',' || it == '"' || it == '\n' || it == '\r' } -> "\"" + v.replace("\"", "\"\"") + "\""
        else -> v
    }

    /** Escritor JSON minimo (la app no trae libreria JSON y org.json no corre en pruebas JVM). */
    private class Json(private val zone: ZoneId) {
        private val sb = StringBuilder()
        /** Por contenedor abierto: si ya tiene elementos (para la coma). */
        private val hasItems = ArrayDeque<Boolean>()
        private var afterKey = false

        private fun beginValue() {
            if (afterKey) { afterKey = false; return }
            if (hasItems.isNotEmpty()) { if (hasItems.last()) sb.append(','); hasItems[hasItems.lastIndex] = true }
        }
        fun obj(body: Json.() -> Unit) { beginValue(); sb.append('{'); hasItems.addLast(false); body(); hasItems.removeLast(); sb.append('}') }
        fun arr(body: Json.() -> Unit) { beginValue(); sb.append('['); hasItems.addLast(false); body(); hasItems.removeLast(); sb.append(']') }
        fun key(k: String) { beginValue(); str(k); sb.append(':'); afterKey = true }

        fun raw(v: String) { beginValue(); sb.append(v) }
        fun value(v: String?) { beginValue(); if (v == null) sb.append("null") else str(VinMask.mask(v)) }
        fun field(k: String, v: String?) { key(k); value(v) }
        fun field(k: String, v: Double?) { key(k); raw(if (v == null || v.isNaN() || v.isInfinite()) "null" else v.toString()) }
        fun field(k: String, v: Boolean) { key(k); raw(v.toString()) }
        fun map(m: Map<String, String>) { obj { m.forEach { (k, v) -> field(k, v) } } }
        fun base(b: BaseSample) { obj {
            field("coolant_temp_c", b.coolantC); field("rpm", b.rpm); field("speed_kmh", b.speedKmh)
            field("engine_load_pct", b.loadPct); field("voltage_ecu_v", b.ecuV); field("voltage_atrv_v", b.atrvV)
            if (b.at.isNotEmpty()) { key("acquired_at"); obj { b.at.forEach { (k, v) -> field(k, ts(v, zone)) } } }
        } }

        private fun str(v: String) {
            sb.append('"')
            for (ch in v) when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch < ' ' -> sb.append("\\u%04x".format(ch.code))
                else -> sb.append(ch)
            }
            sb.append('"')
        }

        override fun toString() = sb.toString()
    }
}

/** Enmascara cualquier VIN (17 caracteres, sin I, O ni Q): deja el fabricante (WMI) y oculta el resto. */
object VinMask {
    private val vin = Regex("""(?<![A-Z0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Z0-9])""")
    fun mask(text: String): String = vin.replace(text) { m ->
        // Una trama hex de 17 caracteres (7E8 + 7 bytes) no es un VIN: solo enmascara si trae letras de G a Z.
        if (m.value.none { it in 'G'..'Z' }) m.value else m.value.take(3) + "*".repeat(14)
    }
}
