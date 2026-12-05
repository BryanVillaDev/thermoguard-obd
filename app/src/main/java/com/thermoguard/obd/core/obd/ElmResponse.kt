package com.thermoguard.obd.core.obd

enum class ElmError {
    NO_DATA, STOPPED, UNABLE_TO_CONNECT, CAN_ERROR, BUS_ERROR, UNKNOWN_COMMAND, BUFFER_FULL, GENERIC_ERROR, TIMEOUT
}

sealed interface ElmResponse {
    /** Lineas utiles (sin eco, sin SEARCHING..., sin prompt). */
    data class Ok(val lines: List<String>) : ElmResponse
    data class Error(val error: ElmError, val raw: String) : ElmResponse
}

object Elm327Parser {

    private val errorMap = listOf(
        "NO DATA" to ElmError.NO_DATA,
        "STOPPED" to ElmError.STOPPED,
        "UNABLE TO CONNECT" to ElmError.UNABLE_TO_CONNECT,
        "CAN ERROR" to ElmError.CAN_ERROR,
        "BUS ERROR" to ElmError.BUS_ERROR,
        "BUS BUSY" to ElmError.BUS_ERROR,
        "BUS INIT: ...ERROR" to ElmError.BUS_ERROR,
        "FB ERROR" to ElmError.BUS_ERROR,
        "DATA ERROR" to ElmError.GENERIC_ERROR,
        "<RX ERROR" to ElmError.GENERIC_ERROR,
        "RX ERROR" to ElmError.GENERIC_ERROR,
        "BUFFER FULL" to ElmError.BUFFER_FULL,
        "ERR" to ElmError.GENERIC_ERROR,
    )

    /**
     * Interpreta la respuesta cruda acumulada hasta el prompt '>'.
     * [command] se usa para descartar el eco si ATE0 todavia no aplico.
     */
    fun parse(raw: String, command: String): ElmResponse {
        val cmd = command.trim().uppercase().replace(" ", "")
        val lines = raw.replace(">", "")
            .split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.replace(" ", "").uppercase() == cmd }
            .map { it.removePrefix("SEARCHING...").trim() }
            .filterNot { it.uppercase().startsWith("SEARCHING") }
            .filterNot { it.uppercase() == "BUS INIT: ...OK" || it.uppercase() == "BUS INIT: ..." }
            .filter { it.isNotEmpty() }

        if (lines.isEmpty()) return ElmResponse.Error(ElmError.NO_DATA, raw)
        if (lines.any { it == "?" }) return ElmResponse.Error(ElmError.UNKNOWN_COMMAND, raw)
        for (line in lines) {
            val up = line.uppercase()
            errorMap.firstOrNull { up.startsWith(it.first) || up.contains(it.first) && it.first.length > 3 }
                ?.let { return ElmResponse.Error(it.second, raw) }
        }
        return ElmResponse.Ok(lines)
    }

    /**
     * Extrae los bytes de datos que siguen a la cabecera de respuesta (modo+0x40, pid) de un
     * PID de modo 01. Soporta espacios o no, varias ECUs (toma la primera valida) y lineas
     * de trama multiple "0: ..." de ISO-TP. Devuelve null si no hay respuesta valida.
     */
    fun payload(lines: List<String>, mode: Int, pid: Int): IntArray? = payloadAfter(lines, intArrayOf(mode + 0x40, pid))

    /** Bytes que siguen a [header] (p. ej. 62 1E 1C de un DID de modo 22) en la primera linea que lo tenga. */
    fun payloadAfter(lines: List<String>, header: IntArray): IntArray? {
        for (bytes in lines.mapNotNull { hexBytes(it) }) {
            val idx = indexOf(bytes, header)
            if (idx >= 0) return bytes.copyOfRange(idx + header.size, bytes.size)
        }
        return null
    }

    /** Todas las respuestas validas (una por ECU) para un PID, util para bitmaps de varias ECUs. */
    fun allPayloads(lines: List<String>, mode: Int, pid: Int): List<IntArray> {
        val header = intArrayOf(mode + 0x40, pid)
        return lines.mapNotNull { hexBytes(it) }.mapNotNull { bytes ->
            val idx = indexOf(bytes, header)
            if (idx >= 0) bytes.copyOfRange(idx + header.size, bytes.size) else null
        }
    }

    /** Convierte una linea hex ("41 05 82", "410582", "0: 43 02 ...") en bytes. Null si no es hex. */
    fun hexBytes(line: String): IntArray? {
        var s = line.trim()
        val colon = s.indexOf(':')
        if (colon in 1..2) s = s.substring(colon + 1)
        s = s.replace(" ", "")
        if (s.isEmpty() || s.length % 2 != 0) return null
        if (!s.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) return null
        return IntArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16) }
    }

    /** Lineas de datos sin el contador de longitud ISO-TP ("00A") que antecede a las tramas multiples. */
    fun dataLines(lines: List<String>): List<String> =
        lines.filterNot { it.length == 3 && it.all { c -> c.isDigit() || c.uppercaseChar() in 'A'..'F' } }

    private fun indexOf(bytes: IntArray, header: IntArray): Int {
        for (i in 0..bytes.size - header.size) {
            if ((header.indices).all { bytes[i + it] == header[it] }) return i
        }
        return -1
    }
}
