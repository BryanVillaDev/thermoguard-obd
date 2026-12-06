package com.thermoguard.obd.core.obd

/** Metricas leidas. Modo 01 y un DID de lectura de modo 22. Nunca se envian comandos de control. */
enum class Metric(
    val pid: Int,
    val label: String,
    val unit: String,
    /** Intervalo base de sondeo en ms. */
    val baseIntervalMs: Long,
) {
    COOLANT(0x05, "Refrigerante", "°C", 750),
    RPM(0x0C, "RPM", "rpm", 1500),
    SPEED(0x0D, "Velocidad", "km/h", 1500),
    ENGINE_LOAD(0x04, "Carga motor", "%", 2000),
    ECU_VOLTAGE(0x42, "Voltaje ECU", "V", 2500),
    INTAKE_TEMP(0x0F, "Temp. admision", "°C", 10_000),
    OIL_TEMP(0x5C, "Temp. aceite", "°C", 10_000),

    // Secundarios cada 10 s (no le roban tasa al refrigerante). 0146 y 0133 solo si el bitmap los declara.
    MAF(0x10, "Flujo de aire (MAF)", "g/s", 10_000),
    MAP(0x0B, "Presión admisión (MAP)", "kPa", 10_000),
    TIMING_ADVANCE(0x0E, "Avance de encendido", "°", 10_000),
    STFT1(0x06, "Ajuste corto combustible B1", "%", 10_000),
    LTFT1(0x07, "Ajuste largo combustible B1", "%", 10_000),
    RUN_TIME(0x1F, "Tiempo desde arranque", "s", 10_000),
    AMBIENT_TEMP(0x46, "Temp. ambiente", "°C", 10_000),
    BARO(0x33, "Presión barométrica", "kPa", 10_000),

    /** Km desde que se borraron los codigos (contador de la ECU, entero): acota los km del viaje. */
    DISTANCE_SINCE_CLEAR(0x31, "Distancia (contador ECU)", "km", 30_000),

    /** Voltaje medido por el adaptador en su pin 16 (ATRV), no por la ECU. */
    ADAPTER_VOLTAGE(-1, "Voltaje adaptador", "V", 5000),

    /**
     * Temperatura del aceite de la caja automatica (ATF): DID 1E1C de Mazda/Ford por modo 22, con la
     * cabecera del modulo que conteste (TCM 7E1 o PCM 7E0). No es OBD-II estandar: se sondea al conectar.
     */
    ATF_TEMP(-2, "Temp. ATF", "°C", 5000),

    /**
     * Demanda de la PCM al electroventilador (DID 03B9, 7E0 a 7E8). Experimental: solo entra al sondeo si
     * respondio positivo en esta conexion y nunca decide alertas ni el estado termico.
     */
    FAN_DUTY(-3, "Demanda electroventilador (PCM)", "%", 1500),

    /** Estado del compresor del A/C segun OBDb (DID 099B, byte A: 0 apagado, 1 encendido). Experimental. */
    AC_STATE(-4, "Compresor A/C", "", 2500),

    /** Voltaje de salida del generador calculado por la PCM (DID 16E9, uint16BE / 8). Experimental. */
    GEN_V(-5, "Voltaje alternador (PCM)", "V", 4000),

    /** Duty de la bobina de campo del generador (DID 16E8, uint16BE x 200 / 65535). Experimental. */
    GEN_FC(-6, "Excitación alternador (PCM)", "%", 4000);

    val command: String get() = when (this) {
        ADAPTER_VOLTAGE -> "ATRV"
        ATF_TEMP -> ATF_DID_COMMAND
        FAN_DUTY, AC_STATE, GEN_V, GEN_FC -> "22%04X".format(experimentalDid!!)
        else -> "01%02X".format(pid)
    }

    /** DID de modo 22 en la PCM (7E0) de las metricas experimentales; null en el resto. */
    val experimentalDid: Int? get() = when (this) {
        FAN_DUTY -> 0x03B9
        AC_STATE -> 0x099B
        GEN_V -> 0x16E9
        GEN_FC -> 0x16E8
        else -> null
    }

    /** Bytes de datos exactos tras 62 DIDhi DIDlo. */
    val experimentalDataBytes: Int get() = 2 // 099B tambien trae 2 bytes (OBDb 7E80562099B0100 y este carro 62 09 9B 04 00); se usa el A

    /** Varios comandos por lectura (ATSH, consulta y restauracion de 7DF): ocupa mas el adaptador. */
    val multiCommand: Boolean get() = this == ATF_TEMP || experimentalDid != null

    /** Fuera del modo 01: no aparece en los bitmaps de PIDs soportados. */
    val isStandardPid: Boolean get() = pid >= 0

    companion object {
        const val ATF_DID_COMMAND = "221E1C"
    }
}

object PidDecoder {

    /** Decodifica los bytes de datos (A, B, ...) de un PID de modo 01. Null si faltan bytes. */
    fun decode(metric: Metric, d: IntArray): Double? {
        fun need(n: Int) = d.size >= n
        return when (metric) {
            Metric.COOLANT, Metric.INTAKE_TEMP, Metric.OIL_TEMP, Metric.AMBIENT_TEMP -> if (need(1)) d[0] - 40.0 else null
            Metric.MAF -> if (need(2)) (256.0 * d[0] + d[1]) / 100.0 else null
            Metric.MAP, Metric.BARO -> if (need(1)) d[0].toDouble() else null
            Metric.TIMING_ADVANCE -> if (need(1)) d[0] / 2.0 - 64.0 else null
            Metric.STFT1, Metric.LTFT1 -> if (need(1)) d[0] * 100.0 / 128.0 - 100.0 else null
            Metric.RUN_TIME -> if (need(2)) 256.0 * d[0] + d[1] else null
            Metric.RPM -> if (need(2)) (256.0 * d[0] + d[1]) / 4.0 else null
            Metric.SPEED -> if (need(1)) d[0].toDouble() else null
            Metric.ENGINE_LOAD -> if (need(1)) d[0] * 100.0 / 255.0 else null
            Metric.ECU_VOLTAGE -> if (need(2)) (256.0 * d[0] + d[1]) / 1000.0 else null
            Metric.DISTANCE_SINCE_CLEAR -> if (need(2)) 256.0 * d[0] + d[1] else null
            Metric.ADAPTER_VOLTAGE -> null
            // Igual a int16BE / 16 de OBDb Mazda-3 (MAZDA3_TRANS_T_V6 y MAZDA3_TOT_7E0, ver MazdaLabCatalog TCM_1E1C).
            // shortcut: formula comunitaria (SIGNED(A)*256+B)/16 sin confirmar en el BL; el CSV guarda 2 decimales
            // para recuperar el crudo (valor*16) y recalibrar con una lectura de referencia.
            Metric.ATF_TEMP -> if (need(2)) (((d[0].toByte().toInt()) * 256 + d[1]) / 16.0).takeIf { it in -40.0..160.0 } else null
            // OBDb MAZDA3_COOLING_FAN_DUTY: uint16BE x 40 / 13107. Sin tope: mas de 100 % se conserva y se marca.
            Metric.FAN_DUTY -> if (need(2)) (d[0] * 256 + d[1]) * 40.0 / 13107.0 else null
            Metric.AC_STATE -> if (need(1)) d[0].toDouble() else null
            Metric.GEN_V -> if (need(2)) (d[0] * 256 + d[1]) / 8.0 else null
            Metric.GEN_FC -> if (need(2)) (d[0] * 256 + d[1]) * 200.0 / 65535.0 else null
        }
    }

    /** Decodifica la respuesta completa de un PID. Null si no hay respuesta valida (nunca 0). */
    fun decodeResponse(metric: Metric, response: ElmResponse): Double? {
        if (response !is ElmResponse.Ok) return null
        if (metric == Metric.ADAPTER_VOLTAGE) return parseAtrv(response.lines)
        if (metric.experimentalDid != null) return ExperimentalDid.payload(metric, response)?.let { decode(metric, it) }
        // Con el motor en marcha varios modulos contestan 0131, cada uno con su propio contador y en orden
        // variable: se toma siempre el mayor para no saltar de una serie a otra.
        if (metric == Metric.DISTANCE_SINCE_CLEAR) {
            return Elm327Parser.allPayloads(response.lines, 0x01, metric.pid).mapNotNull { decode(metric, it) }.maxOrNull()
        }
        val payload = (if (metric == Metric.ATF_TEMP) Elm327Parser.payloadAfter(response.lines, intArrayOf(0x62, 0x1E, 0x1C))
        else Elm327Parser.payload(response.lines, 0x01, metric.pid)) ?: return null
        return decode(metric, payload)
    }

    /** Rango que el ELM327 puede reportar estando vivo: se alimenta del mismo pin 16 que mide. */
    val ATRV_PLAUSIBLE_V = 6.0..30.0

    private val atrvLine = Regex("""(\d{1,2})(\.\d{1,2})? ?V""")

    /**
     * Validacion estricta de ATRV: una sola linea con el formato del ELM327 ("12.6V", "14.10V").
     * Basura, otras unidades ("mV", coma decimal), varias lineas (respuesta corrida de otro comando) o
     * una respuesta truncada sin la "V" devuelven null. Un valor alto pero posible (16,3 V) se acepta:
     * se conserva como evidencia, no se descarta aqui.
     */
    fun parseAtrv(lines: List<String>): Double? {
        val line = lines.singleOrNull()?.trim() ?: return null
        val m = atrvLine.matchEntire(line) ?: return null
        return (m.groupValues[1] + m.groupValues[2]).toDoubleOrNull()?.takeIf { it in ATRV_PLAUSIBLE_V }
    }
}

object SupportedPids {

    /** PIDs de bitmap: 0x00, 0x20, 0x40, ... 0xC0. */
    val bitmapPids = (0x00..0xC0 step 0x20).toList()

    /** Convierte 4 bytes de bitmap para la base [base] en el conjunto de PIDs soportados. */
    fun fromBitmap(base: Int, bytes: IntArray): Set<Int> {
        if (bytes.size < 4) return emptySet()
        val out = mutableSetOf<Int>()
        for (i in 0 until 32) {
            val byte = bytes[i / 8]
            if (byte and (0x80 shr (i % 8)) != 0) out += base + i + 1
        }
        return out
    }
}

data class Dtc(val code: String, val pending: Boolean)

object DtcDecoder {

    /** 2 bytes -> "P0118". */
    fun decode(a: Int, b: Int): String {
        val letter = "PCBU"[(a shr 6) and 0x3]
        return "%c%d%X%02X".format(letter, (a shr 4) and 0x3, a and 0xF, b)
    }

    /**
     * Parsea la respuesta de modo 03/07. [isCan]: en CAN el primer byte tras 43/47 es el numero
     * de codigos; en protocolos antiguos cada linea trae 3 pares, rellenos con 0000.
     */
    fun parse(lines: List<String>, mode: Int, isCan: Boolean): List<String> {
        val resp = mode + 0x40
        val data = Elm327Parser.dataLines(lines)
        val codes = mutableListOf<String>()
        if (isCan) {
            // Las tramas multiples "0: 43 02 ..." "1: ..." se concatenan por ECU.
            val bytes = data.mapNotNull { Elm327Parser.hexBytes(it) }.flatMap { it.toList() }
            var i = 0
            while (i < bytes.size) {
                if (bytes[i] == resp && i + 1 < bytes.size) {
                    val count = bytes[i + 1]
                    var j = i + 2
                    repeat(count) {
                        if (j + 1 < bytes.size) codes += decode(bytes[j], bytes[j + 1])
                        j += 2
                    }
                    i = j
                } else i++
            }
        } else {
            for (line in data) {
                val bytes = Elm327Parser.hexBytes(line) ?: continue
                if (bytes.isEmpty() || bytes[0] != resp) continue
                var j = 1
                while (j + 1 < bytes.size) {
                    if (bytes[j] != 0 || bytes[j + 1] != 0) codes += decode(bytes[j], bytes[j + 1])
                    j += 2
                }
            }
        }
        return codes.distinct()
    }
}
