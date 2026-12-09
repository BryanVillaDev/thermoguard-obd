package com.thermoguard.obd.core.obd

enum class DtcReadStatus {
    /** Al menos una ECU contesto con un mensaje valido (puede traer 0 codigos). */
    OK,

    /** NO DATA: ninguna ECU contesto. No es un fallo del carro. */
    NO_RESPONSE,

    /** Llego algo pero ningun mensaje se entiende (basura, otro modo, multitrama truncada). */
    INVALID,

    /** Error del adaptador o del bus: ver [DtcReadResult.error]. */
    ERROR,
}

data class DtcReadResult(
    /** 0x03 confirmados, 0x07 pendientes, 0x0A permanentes. */
    val mode: Int,
    val status: DtcReadStatus,
    /** Codigos sin repetir de todas las ECUs, en orden de llegada. */
    val codes: List<String>,
    /** Codigos de cada mensaje valido (uno por ECU), en orden de llegada. */
    val perEcu: List<List<String>>,
    /** Mensajes descartados por invalidos (por ejemplo un 7F o una multitrama incompleta). */
    val invalidMessages: Int,
    /** Respuesta original: lineas utiles o el texto crudo del error. */
    val raw: String,
    val error: ElmError? = null,
)

/**
 * DTC de modos 03, 07 y 0A en ISO 15765-4 con ATH0: cada ECU manda `4x NN` (cantidad) y NN pares de bytes,
 * en una linea (trama unica) o como multitrama del ELM327 ("00A", "0: ...", "1: ...").
 * shortcut: solo CAN y mensajes de ECUs seguidos; con ATH0 dos multitramas intercaladas no se pueden separar
 * (se descartan como invalidas), si aparece en el carro habria que leer con ATH1.
 */
object DtcReader {

    val MODES = setOf(0x03, 0x07, 0x0A)

    fun command(mode: Int): String = "%02X".format(mode)

    fun read(mode: Int, response: ElmResponse): DtcReadResult {
        require(mode in MODES) { "Modo de DTC no valido: %02X".format(mode) }
        if (response is ElmResponse.Error) {
            val noData = response.error == ElmError.NO_DATA
            return DtcReadResult(mode, if (noData) DtcReadStatus.NO_RESPONSE else DtcReadStatus.ERROR,
                emptyList(), emptyList(), 0, response.raw, if (noData) null else response.error)
        }
        val lines = (response as ElmResponse.Ok).lines
        val decoded = messages(lines).map { codesOf(mode, it) }
        val valid = decoded.filterNotNull()
        return DtcReadResult(
            mode = mode,
            status = if (valid.isEmpty()) DtcReadStatus.INVALID else DtcReadStatus.OK,
            codes = valid.flatten().distinct(),
            perEcu = valid,
            invalidMessages = decoded.size - valid.size,
            raw = lines.joinToString("\n"),
        )
    }

    /** Codigos de un mensaje `4x NN codigos...`, sin el relleno 0000. Null si no es de este modo o le faltan bytes. */
    private fun codesOf(mode: Int, bytes: IntArray): List<String>? {
        if (bytes.size < 2 || bytes[0] != mode + 0x40) return null
        val count = bytes[1]
        if (2 + count * 2 > bytes.size) return null
        return (0 until count).map { bytes[2 + it * 2] to bytes[3 + it * 2] }
            .filter { (a, b) -> a != 0 || b != 0 }
            .map { (a, b) -> DtcDecoder.decode(a, b) }
    }

    private val lengthLine = Regex("[0-9A-Fa-f]{3}")
    private val frameLine = Regex("([0-9A-Fa-f]):.*")

    private class MultiFrame(val length: Int?) {
        val bytes = mutableListOf<Int>()
        var next = 0
    }

    /**
     * Agrupa las lineas en mensajes (uno por ECU): cada linea hex suelta es una trama unica; una linea de
     * longitud abre una multitrama y sus "N:" se juntan en orden y se recortan a esa longitud (quita el
     * relleno). Una multitrama incompleta o fuera de orden se devuelve vacia para contarla como invalida.
     */
    internal fun messages(lines: List<String>): List<IntArray> {
        val out = mutableListOf<IntArray>()
        var cur: MultiFrame? = null
        fun close() {
            val m = cur ?: return
            cur = null
            out += if (m.length == null) m.bytes.toIntArray()
            else if (m.bytes.size >= m.length) m.bytes.take(m.length).toIntArray()
            else IntArray(0)
        }
        for (line in lines.map { it.trim() }) {
            when {
                lengthLine.matches(line) -> { close(); cur = MultiFrame(line.toInt(16)) }
                frameLine.matches(line) -> {
                    val idx = line.substringBefore(':').toInt(16)
                    val bytes = Elm327Parser.hexBytes(line)
                    val m = cur
                    if (bytes != null && m != null && idx == m.next) {
                        m.bytes += bytes.toList()
                        m.next = (m.next + 1) % 16
                        if (m.length != null && m.bytes.size >= m.length) close()
                    } else if (bytes != null && idx == 0) {
                        // "0:" sin linea de longitud: otra multitrama empieza aqui.
                        close()
                        cur = MultiFrame(null).also { it.bytes += bytes.toList(); it.next = 1 }
                    } else {
                        // Trama ilegible o fuera de orden: el mensaje en curso (o esta trama suelta) es invalido.
                        cur = null
                        out += IntArray(0)
                    }
                }
                else -> { close(); out += Elm327Parser.hexBytes(line) ?: IntArray(0) }
            }
        }
        close()
        return out
    }
}
