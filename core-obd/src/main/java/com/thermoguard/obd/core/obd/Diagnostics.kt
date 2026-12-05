package com.thermoguard.obd.core.obd

/** Monitor de readiness (modo 01 PID 01): solo los que el vehiculo declara soportados. */
data class Monitor(val name: String, val complete: Boolean)

data class Readiness(
    val milOn: Boolean,
    val dtcCount: Int,
    val compressionIgnition: Boolean,
    val monitors: List<Monitor>,
) {
    val incomplete get() = monitors.filterNot { it.complete }
}

data class FreezeFrameValue(val pid: Int, val name: String, val value: String)

data class FreezeFrame(val dtc: String?, val values: List<FreezeFrameValue>)

/** Resultado de una prueba de modo 06 (CAN). Valores crudos: la escala depende del UASID (J1979, sin verificar). */
data class MonitorTest(
    val mid: Int,
    val tid: Int,
    val uasid: Int,
    val value: Int,
    val min: Int,
    val max: Int,
) {
    val passed get() = value in min..max
    val midName get() = Mode06.midName(mid)
}

object Diagnostics {

    /**
     * Bytes de una respuesta que puede venir en tramas multiples ISO-TP ("014", "0: 49 02 01 ...",
     * "1: ..."): se quita el contador de longitud y se concatenan las tramas en orden.
     * Shortcut: con ATH0 no se distinguen dos ECU que respondan en varias tramas; se toma el conjunto.
     */
    fun joinedBytes(lines: List<String>): IntArray {
        val all = Elm327Parser.dataLines(lines).mapNotNull { Elm327Parser.hexBytes(it) }.flatMap { it.toList() }.toIntArray()
        // El contador ("014" = 20 bytes) permite descartar el relleno de la ultima trama.
        val len = lines.firstOrNull { it.length == 3 && it.all { c -> c.isDigit() || c.uppercaseChar() in 'A'..'F' } }?.toInt(16)
        return if (len != null && len < all.size) all.copyOf(len) else all
    }

    /**
     * VIN (0902), nombre de ECU (090A) o CALID (0904): texto ASCII tras 49 PID.
     * CAN: 49 02 01 + 17 caracteres. Protocolos antiguos: una linea "49 02 nn" + 4 bytes por trama.
     */
    fun mode9Text(lines: List<String>, pid: Int): String? {
        val data = Elm327Parser.dataLines(lines).mapNotNull { Elm327Parser.hexBytes(it) }
        val perLine = data.filter { it.size >= 3 && it[0] == 0x49 && it[1] == pid }
        val chars = if (perLine.size > 1) {
            perLine.sortedBy { it[2] }.flatMap { it.drop(3) }
        } else {
            val all = joinedBytes(lines)
            val i = (0 until all.size - 1).firstOrNull { all[it] == 0x49 && all[it + 1] == pid } ?: return null
            all.drop(i + 3) // 49, PID, cantidad de elementos
        }
        val text = chars.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim()
        return text.ifEmpty { null }
    }

    /** VIN: 17 caracteres; si sobran (relleno), se toman los ultimos 17. */
    fun vin(lines: List<String>): String? = mode9Text(lines, 0x02)?.let { if (it.length > 17) it.takeLast(17) else it }

    /** Año de modelo desde la posicion 10 del VIN (ciclo de 30 años; se elige el mas reciente no futuro). */
    fun vinModelYear(vin: String, currentYear: Int): Int? {
        if (vin.length != 17) return null
        val code = "ABCDEFGHJKLMNPRSTVWXY123456789"
        val i = code.indexOf(vin[9].uppercaseChar())
        if (i < 0) return null
        var year = 1980 + i
        while (year + 30 <= currentYear + 1) year += 30
        return year
    }

    private val sparkMonitors = listOf(
        "Catalizador", "Catalizador calentado", "Sistema EVAP", "Aire secundario",
        "Refrigerante del A/C", "Sondas de oxígeno", "Calentador de sondas", "EGR / VVT",
    )
    private val compressionMonitors = listOf(
        "Catalizador NMHC", "NOx / SCR", null, "Presión de sobrealimentación",
        null, "Sensor de gases de escape", "Filtro de partículas", "EGR / VVT",
    )
    private val continuousMonitors = listOf("Detección de fallos de encendido", "Sistema de combustible", "Componentes")

    /** Modo 01 PID 01: A = MIL y cantidad de DTC; B = continuos; C/D = no continuos (soportado / incompleto). */
    fun readiness(d: IntArray): Readiness? {
        if (d.size < 4) return null
        val (a, b, c, dd) = d
        val compression = b and 0x08 != 0
        val monitors = mutableListOf<Monitor>()
        continuousMonitors.forEachIndexed { i, name ->
            if (b and (1 shl i) != 0) monitors += Monitor(name, complete = b and (1 shl (i + 4)) == 0)
        }
        (if (compression) compressionMonitors else sparkMonitors).forEachIndexed { i, name ->
            if (name != null && c and (1 shl i) != 0) monitors += Monitor(name, complete = dd and (1 shl i) == 0)
        }
        return Readiness(milOn = a and 0x80 != 0, dtcCount = a and 0x7F, compressionIgnition = compression, monitors = monitors)
    }

    /** Valor legible de un PID del freeze frame; los PID fuera de la tabla van en hex crudo. */
    fun freezeFrameValue(pid: Int, data: IntArray): FreezeFrameValue? {
        if (data.isEmpty()) return null
        if (pid == 0x03) return FreezeFrameValue(pid, "Sistema de combustible", StandardPids.fuelSystemStatus(data[0]))
        val def = StandardPids.def(pid)
        val v = StandardPids.decode(pid, data)
        return if (def != null && v != null) {
            FreezeFrameValue(pid, def.name, formatNumber(v) + if (def.unit.isNotEmpty()) " ${def.unit}" else "")
        } else {
            FreezeFrameValue(pid, "PID 0x%02X".format(pid), data.joinToString(" ") { "%02X".format(it) })
        }
    }

    private fun formatNumber(v: Double): String =
        if (v == Math.floor(v) && kotlin.math.abs(v) < 1e7) v.toLong().toString() else String.format(java.util.Locale("es", "CO"), "%.2f", v)
}

object Mode06 {

    /** Registros de 9 bytes tras 0x46: MID, TID, UASID, valor, minimo, maximo (CAN, ISO 15765). */
    fun parse(lines: List<String>): List<MonitorTest> {
        val bytes = Diagnostics.joinedBytes(lines)
        val start = bytes.indexOf(0x46)
        if (start < 0) return emptyList()
        val out = mutableListOf<MonitorTest>()
        var i = start + 1
        while (i + 9 <= bytes.size) {
            val uasid = bytes[i + 2]
            fun word(k: Int): Int {
                val w = 256 * bytes[k] + bytes[k + 1]
                return if (uasid >= 0x80 && w >= 0x8000) w - 0x10000 else w // UASID 0x80+ son con signo
            }
            out += MonitorTest(bytes[i], bytes[i + 1], uasid, word(i + 3), word(i + 5), word(i + 7))
            i += 9
        }
        return out
    }

    fun midName(mid: Int): String = when (mid) {
        in 0x01..0x10 -> "Sonda de oxígeno B${(mid - 1) / 4 + 1}S${(mid - 1) % 4 + 1}"
        0x21 -> "Catalizador banco 1"
        0x22 -> "Catalizador banco 2"
        0x31, 0x32 -> "EGR / VVT"
        0x35, 0x36 -> "VVT"
        0x39 -> "EVAP (fuga 0,150\")"
        0x3A -> "EVAP (fuga 0,090\")"
        0x3B -> "EVAP (fuga 0,040\")"
        0x3C -> "EVAP (fuga 0,020\")"
        0x3D -> "Válvula de purga"
        in 0x41..0x50 -> "Calentador de sonda B${(mid - 0x41) / 4 + 1}S${(mid - 0x41) % 4 + 1}"
        0x71 -> "Aire secundario"
        0x81 -> "Sistema de combustible banco 1"
        0x82 -> "Sistema de combustible banco 2"
        0xA1 -> "Fallos de encendido (general)"
        in 0xA2..0xAD -> "Fallos de encendido cilindro ${mid - 0xA1}"
        else -> "Monitor 0x%02X".format(mid)
    }
}
