package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.ElmError
import com.thermoguard.obd.core.obd.ElmResponse

/**
 * Estado de validacion de un candidato. Una respuesta positiva confirma que el modulo responde al
 * identificador, no su significado ni su formula. NO_DATA no prueba incompatibilidad.
 * VEHICLE_VALIDATED solo lo pone el usuario, a mano y con una nota: el clasificador nunca lo devuelve.
 */
enum class ValidationStatus(val label: String) {
    NOT_TESTED("Sin probar"),
    POSITIVE_RESPONSE("Respuesta positiva"),
    NEGATIVE_RESPONSE("Respuesta negativa"),
    NO_DATA("NO DATA"),
    TIMEOUT("Sin respuesta (timeout)"),
    ADAPTER_ERROR("Error del adaptador"),
    INVALID_PAYLOAD("Respuesta inválida"),
    CANDIDATE_DECODED("Candidato decodificado"),
    VEHICLE_VALIDATED("Validado a mano en el vehículo");

    /** El modulo contesto positivamente al identificador (con o sin valor decodificado). */
    val responded get() = this == POSITIVE_RESPONSE || this == CANDIDATE_DECODED || this == VEHICLE_VALIDATED
}

/** Trama CAN tal como la muestra el ELM327 con ATH1: cabecera y bytes de datos (PCI incluido). */
data class CanFrame(val header: String, val bytes: List<Int>)

/** Mensaje ISO-TP reensamblado de un emisor. */
data class IsoTpMessage(val header: String, val data: List<Int>)

data class IsoTpResult(val frames: List<CanFrame>, val messages: List<IsoTpMessage>, val error: String? = null)

object IsoTp {

    /**
     * Separa cabecera y datos de cada linea (con o sin espacios). En CAN de 11 bits la cabecera son 3
     * digitos hex; en 29 bits, 8. Null si alguna linea no es una trama hex valida.
     */
    fun frames(lines: List<String>, is29Bit: Boolean = false): List<CanFrame>? {
        val h = if (is29Bit) 8 else 3
        return lines.map { line ->
            val s = line.replace(" ", "").uppercase()
            if (s.length <= h || (s.length - h) % 2 != 0 || !s.all { it.isDigit() || it in 'A'..'F' }) return null
            CanFrame(s.take(h), (h until s.length step 2).map { s.substring(it, it + 2).toInt(16) })
        }
    }

    /**
     * Reensambla por emisor: trama unica (PCI 0x0L), primera trama (0x1LLL) y consecutivas (0x2N, N de
     * 1 a F y vuelta a 0). El control de flujo (0x3) se ignora. Errores de secuencia o mensajes
     * incompletos se informan en [IsoTpResult.error].
     */
    fun reassemble(frames: List<CanFrame>): IsoTpResult {
        class Partial(val len: Int, val buf: MutableList<Int>, var seq: Int)
        val open = mutableMapOf<String, Partial>()
        val out = mutableListOf<IsoTpMessage>()
        fun fail(msg: String) = IsoTpResult(frames, out, msg)
        for (f in frames) {
            val pci = f.bytes.firstOrNull() ?: return fail("Trama vacía de ${f.header}")
            when (pci shr 4) {
                0x0 -> {
                    val len = pci and 0xF
                    if (len == 0 || len > f.bytes.size - 1) return fail("Longitud de trama única inválida ($len) de ${f.header}")
                    out += IsoTpMessage(f.header, f.bytes.subList(1, 1 + len))
                }
                0x1 -> {
                    if (f.bytes.size < 2) return fail("Primera trama corta de ${f.header}")
                    val len = ((pci and 0xF) shl 8) or f.bytes[1]
                    if (len < 7) return fail("Primera trama con longitud $len de ${f.header}")
                    open[f.header] = Partial(len, f.bytes.drop(2).toMutableList(), 1)
                }
                0x2 -> {
                    val p = open[f.header] ?: return fail("Trama consecutiva sin primera trama de ${f.header}")
                    if ((pci and 0xF) != p.seq) return fail("Secuencia ISO-TP rota de ${f.header}: llegó ${pci and 0xF}, se esperaba ${p.seq}")
                    p.buf += f.bytes.drop(1)
                    p.seq = (p.seq + 1) and 0xF
                    if (p.buf.size >= p.len) {
                        out += IsoTpMessage(f.header, p.buf.take(p.len))
                        open.remove(f.header)
                    }
                }
                0x3 -> {}
                else -> return fail("PCI desconocido 0x%02X de %s".format(pci, f.header))
            }
        }
        if (open.isNotEmpty()) return fail("Multitrama incompleta de ${open.keys.joinToString()}")
        return IsoTpResult(frames, out)
    }
}

/** Resultado de clasificar una respuesta experimental. Siempre conserva las tramas originales. */
data class LabResult(
    val status: ValidationStatus,
    val detail: String,
    val responseHeader: String? = null,
    val frames: List<CanFrame> = emptyList(),
    /** Mensaje reensamblado completo (servicio, DID y datos). */
    val message: List<Int>? = null,
    /** Datos tras 62 DID (o 41 PID). */
    val payload: List<Int>? = null,
    val nrc: Int? = null,
    /** Valor por senal; solo si el estado es CANDIDATE_DECODED o POSITIVE_RESPONSE. */
    val values: Map<String, Double?> = emptyMap(),
)

object LabClassifier {

    val NRC_NAMES = mapOf(
        0x10 to "generalReject", 0x11 to "serviceNotSupported", 0x12 to "subFunctionNotSupported",
        0x13 to "incorrectMessageLengthOrInvalidFormat", 0x14 to "responseTooLong", 0x21 to "busyRepeatRequest",
        0x22 to "conditionsNotCorrect", 0x31 to "requestOutOfRange", 0x33 to "securityAccessDenied",
        0x78 to "requestCorrectlyReceivedResponsePending", 0x7E to "subFunctionNotSupportedInActiveSession",
        0x7F to "serviceNotSupportedInActiveSession",
    )

    fun nrcName(nrc: Int) = NRC_NAMES[nrc] ?: "NRC desconocido"

    /** Respuesta (con ATH1) a la consulta de [c]. Nunca devuelve VEHICLE_VALIDATED. */
    fun classify(c: LabCandidate, response: ElmResponse, is29Bit: Boolean = false): LabResult {
        if (response is ElmResponse.Error) {
            val status = when (response.error) {
                ElmError.NO_DATA -> ValidationStatus.NO_DATA
                ElmError.TIMEOUT -> ValidationStatus.TIMEOUT
                else -> ValidationStatus.ADAPTER_ERROR
            }
            return LabResult(status, response.error.name)
        }
        val lines = (response as ElmResponse.Ok).lines
        val frames = IsoTp.frames(lines, is29Bit) ?: return LabResult(ValidationStatus.INVALID_PAYLOAD, "No son tramas CAN con cabecera: ${lines.joinToString(" | ")}")
        val iso = IsoTp.reassemble(frames)
        if (iso.error != null) return LabResult(ValidationStatus.INVALID_PAYLOAD, iso.error, frames = frames)
        val expected = c.ecu.responseHeader
        val mine = iso.messages.filter { it.header == expected }
        if (mine.isEmpty()) {
            val others = iso.messages.map { it.header }.distinct()
            return LabResult(ValidationStatus.INVALID_PAYLOAD,
                if (others.isEmpty()) "Sin mensajes" else "Respondió ${others.joinToString()}, se esperaba $expected", frames = frames)
        }
        // 7F xx 78 = "respuesta pendiente": vale el mensaje que llega despues.
        val msg = mine.lastOrNull { !(it.data.size >= 3 && it.data[0] == 0x7F && it.data[2] == 0x78) } ?: mine.last()
        val data = msg.data
        val base = LabResult(ValidationStatus.INVALID_PAYLOAD, "", expected, frames, data)
        if (data.firstOrNull() == 0x7F) {
            if (data.size < 3 || data[1] != c.service) return base.copy(detail = "Respuesta negativa malformada")
            return base.copy(status = ValidationStatus.NEGATIVE_RESPONSE, nrc = data[2],
                detail = "NRC 0x%02X %s".format(data[2], nrcName(data[2])))
        }
        val prefix = c.positivePrefix
        if (data.size < prefix.size || prefix.indices.any { data[it] != prefix[it] }) {
            return base.copy(detail = if (data.firstOrNull() == c.service + 0x40) "Identificador distinto del pedido" else "No es una respuesta a ${c.command}")
        }
        val payload = data.drop(prefix.size)
        if (payload.size < c.minPayload) return base.copy(payload = payload, detail = "Payload de ${payload.size} bytes, se esperaban ${c.minPayload}")
        val arr = payload.toIntArray()
        val values = c.signals.associate { it.id to it.decode(arr) }
        val inRange = c.signals.all { s -> values[s.id]?.let { it in s.min..s.max } ?: true }
        val status = if (values.values.any { it != null } && inRange) ValidationStatus.CANDIDATE_DECODED else ValidationStatus.POSITIVE_RESPONSE
        val detail = when {
            !inRange -> "Respuesta positiva, valor fuera del rango documentado"
            status == ValidationStatus.POSITIVE_RESPONSE -> "Respuesta positiva sin valor decodificable"
            else -> "Respuesta positiva; valor experimental sin validar"
        }
        return base.copy(status = status, payload = payload, values = values, detail = detail)
    }
}

fun List<Int>.hex(): String = joinToString(" ") { "%02X".format(it) }

/** Un reintento como maximo, solo ante timeout o error del adaptador, y solo si [canRetry] (seguridad) lo permite. */
suspend fun queryWithRetry(
    c: LabCandidate,
    is29Bit: Boolean,
    canRetry: () -> Boolean,
    send: suspend () -> com.thermoguard.obd.core.obd.RawExchange,
): List<Pair<com.thermoguard.obd.core.obd.RawExchange, LabResult>> {
    val first = send().let { it to LabClassifier.classify(c, it.response, is29Bit) }
    if (first.second.status != ValidationStatus.TIMEOUT && first.second.status != ValidationStatus.ADAPTER_ERROR) return listOf(first)
    if (!canRetry()) return listOf(first)
    return listOf(first, send().let { it to LabClassifier.classify(c, it.response, is29Bit) })
}
