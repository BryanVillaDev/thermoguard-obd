package com.thermoguard.obd.core.obd

/**
 * Lectura estricta de los DID experimentales del tablero (FAN_DUTY, AC_STATE). Con ATH0 no se ve quien
 * contesta, asi que se exige el eco exacto: una sola linea con 62 DIDhi DIDlo y exactamente los bytes
 * esperados (opcionalmente precedida por el PCI de trama unica). Varias tramas, otro DID, otra longitud o
 * una respuesta negativa no son un valor: nunca se convierten en 0.
 */
object ExperimentalDid {

    enum class Outcome { POSITIVE, NO_DATA, NEGATIVE, INVALID, ERROR }

    data class Reading(val outcome: Outcome, val data: List<Int>? = null, val detail: String = "") {
        val rawHex: String? get() = data?.joinToString("") { "%02X".format(it) }
    }

    fun read(metric: Metric, response: ElmResponse): Reading {
        val did = requireNotNull(metric.experimentalDid) { "$metric no es un DID experimental" }
        if (response is ElmResponse.Error) {
            return Reading(if (response.error == ElmError.NO_DATA) Outcome.NO_DATA else Outcome.ERROR, detail = response.error.name)
        }
        val lines = Elm327Parser.dataLines((response as ElmResponse.Ok).lines)
        if (lines.size != 1) return Reading(Outcome.INVALID, detail = "${lines.size} líneas: se esperaba una sola trama")
        val bytes = Elm327Parser.hexBytes(lines[0]) ?: return Reading(Outcome.INVALID, detail = "No es hexadecimal: ${lines[0]}")
        val n = 3 + metric.experimentalDataBytes
        // Con CAF apagado algunos clones muestran el PCI (longitud) de la trama unica: se acepta solo si cuadra.
        val msg = if (bytes.size == n + 1 && bytes[0] == n) bytes.copyOfRange(1, bytes.size) else bytes
        if (msg.size >= 3 && msg[0] == 0x7F && msg[1] == 0x22) return Reading(Outcome.NEGATIVE, detail = "NRC 0x%02X".format(msg[2]))
        if (msg.size < 3 || msg[0] != 0x62 || msg[1] != did shr 8 || msg[2] != did and 0xFF) {
            return Reading(Outcome.INVALID, detail = "Sin el eco 62 %02X %02X".format(did shr 8, did and 0xFF))
        }
        if (msg.size != n) return Reading(Outcome.INVALID, detail = "Longitud ${msg.size - 3}, se esperaban ${metric.experimentalDataBytes} bytes")
        return Reading(Outcome.POSITIVE, msg.copyOfRange(3, n).toList())
    }

    fun payload(metric: Metric, response: ElmResponse): IntArray? = read(metric, response).takeIf { it.outcome == Outcome.POSITIVE }?.data?.toIntArray()
}

/**
 * Cuando una metrica experimental entra y sale del sondeo. Entra tras una respuesta positiva (sondeo al
 * conectar, laboratorio o reintento) y sale de la sesion con [MAX_FAILURES] fallos seguidos (NO DATA,
 * negativa, invalida o error), para no martillear la ECU. Puro: el servicio decide cuando consultar.
 */
class ExperimentalGate {

    enum class Status { NOT_PROBED, ACTIVE, NO_READING }

    private val status = mutableMapOf<Metric, Status>()
    private val failures = mutableMapOf<Metric, Int>()
    /** Respondieron positivo alguna vez en esta conexion. */
    private val everPositive = mutableSetOf<Metric>()

    fun status(m: Metric): Status = status[m] ?: Status.NOT_PROBED
    fun active(m: Metric) = status(m) == Status.ACTIVE

    /** Sondeo al conectar, consulta del laboratorio o reintento: un solo intento, sin reintentos aqui. */
    fun onProbe(m: Metric, positive: Boolean) {
        status[m] = if (positive) Status.ACTIVE else Status.NO_READING
        failures[m] = 0
        if (positive) everPositive += m
    }

    /** Resultado de una lectura del sondeo. Devuelve si sigue activa. */
    fun onPoll(m: Metric, positive: Boolean, ecuAlive: Boolean = true): Boolean {
        if (status(m) != Status.ACTIVE) return false
        // Si la ECU entera calla (llave en ACC, arranque, enlace caido) el fallo no es del DID: no cuenta.
        if (!positive && !ecuAlive) return true
        if (positive) everPositive += m
        failures[m] = if (positive) 0 else (failures[m] ?: 0) + 1
        if ((failures[m] ?: 0) >= MAX_FAILURES) status[m] = Status.NO_READING
        return active(m)
    }

    fun failures(m: Metric) = failures[m] ?: 0

    /**
     * La ECU vuelve a contestar tras un silencio general (ACC, arranque, enlace caido sin desconectar). Las que
     * respondieron antes (en esta conexion o recordadas para este perfil) y quedaron sin lectura vuelven al sondeo
     * con la cuenta en cero: una oportunidad por ciclo. Si fallan 3 veces con la ECU viva, vuelven a salir.
     */
    fun onEcuRecovered(remembered: Set<Metric>): Set<Metric> =
        status.filter { (m, s) -> s == Status.NO_READING && (m in everPositive || m in remembered) }.keys
            .onEach { status[it] = Status.ACTIVE; failures[it] = 0 }.toSet()

    companion object {
        const val MAX_FAILURES = 3

        /** Experimentales del tablero, en el orden en que se sondean al conectar. */
        val POLLED = listOf(Metric.FAN_DUTY, Metric.GEN_V, Metric.GEN_FC, Metric.AC_STATE)

        /**
         * Que sondear una vez al conectar. Ventilador y alternador siempre (respondieron en este BL y OBDb los
         * documenta); el compresor solo si ya respondio para este perfil de ECU, o en un reintento del laboratorio.
         */
        fun connectProbes(remembered: Set<Metric>, retry: Boolean = false): List<Metric> =
            POLLED.filter { it != Metric.AC_STATE || retry || it in remembered }
    }
}

/**
 * DIDs experimentales que respondieron, por calibracion de la PCM (0904, p. ej. LFKGE0000LFXA050). Otro carro
 * (otra CALID) no hereda nada. Formato guardado: "CALID=FAN_DUTY,AC_STATE;OTRA=FAN_DUTY".
 */
object ExperimentalMemory {

    fun parse(text: String?): Map<String, Set<Metric>> = text.orEmpty().split(';').mapNotNull { e ->
        val (calid, list) = e.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        calid.trim().takeIf { it.isNotEmpty() }?.let { c ->
            c to list.split(',').mapNotNull { n -> Metric.entries.find { it.name == n.trim() && it.experimentalDid != null } }.toSet()
        }
    }.toMap()

    fun format(m: Map<String, Set<Metric>>): String =
        m.filterValues { it.isNotEmpty() }.entries.joinToString(";") { (c, s) -> c + "=" + s.map { it.name }.sorted().joinToString(",") }

    /** Lo recordado para esta calibracion; sin calibracion leida no se recuerda nada. */
    fun remembered(text: String?, calid: String?): Set<Metric> = calid?.let { parse(text)[it] }.orEmpty()

    /** Perfil de la ECU: la CALID (0904) y el CVN de la PCM (0906, "CVN:9EBD2E6C"). Cualquiera de los dos basta. */
    fun remembered(text: String?, keys: List<String>): Set<Metric> = keys.flatMap { remembered(text, it) }.toSet()

    /** Guarda la metrica bajo todas las claves leidas del perfil, para encontrarla aunque una no conteste. */
    fun remember(text: String?, keys: List<String>, metric: Metric): String = keys.fold(text.orEmpty()) { t, k -> remember(t, k, metric) }

    fun cvnKey(cvn: String) = "CVN:$cvn"

    fun remember(text: String?, calid: String, metric: Metric): String {
        val m = parse(text).toMutableMap()
        m[calid] = m[calid].orEmpty() + metric
        return format(m)
    }
}
