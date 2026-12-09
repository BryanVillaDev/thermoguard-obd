package com.thermoguard.obd.core.obd

/**
 * PIDs estandar SAE J1979 de modo 01 que se leen ademas de [Metric] (y los que usa el freeze frame).
 * [bytes] es la longitud exacta de datos tras 41 PID: mas corta o mas larga se descarta.
 */
enum class StandardPid(val pid: Int, val bytes: Int, val label: String, val unit: String) {
    ENGINE_LOAD(0x04, 1, "Carga motor", "%"),
    COOLANT(0x05, 1, "Refrigerante", "°C"),
    STFT_B1(0x06, 1, "Ajuste corto combustible B1", "%"),
    LTFT_B1(0x07, 1, "Ajuste largo combustible B1", "%"),
    MAP(0x0B, 1, "Presion multiple admision", "kPa"),
    RPM(0x0C, 2, "RPM", "rpm"),
    SPEED(0x0D, 1, "Velocidad", "km/h"),
    TIMING_ADVANCE(0x0E, 1, "Avance de encendido", "°"),
    INTAKE_TEMP(0x0F, 1, "Temp. admision", "°C"),
    MAF(0x10, 2, "Flujo de aire (MAF)", "g/s"),
    THROTTLE(0x11, 1, "Posicion acelerador", "%"),
    RUN_TIME(0x1F, 2, "Tiempo desde el arranque", "s"),
    BAROMETRIC(0x33, 1, "Presion barometrica", "kPa"),
    AMBIENT_TEMP(0x46, 1, "Temp. ambiente", "°C"),
    OIL_TEMP(0x5C, 1, "Temp. aceite", "°C");

    val command: String get() = "01%02X".format(pid)

    /**
     * Formula J1979 sobre los bytes A, B. Null si la longitud no es exacta. Cada byte ya viene en 0..255
     * (hexBytes), asi que el resultado siempre cae en el rango J1979 del PID.
     */
    fun decode(d: IntArray): Double? {
        if (d.size != bytes) return null
        return when (this) {
            ENGINE_LOAD -> PidDecoder.decode(Metric.ENGINE_LOAD, d)
            COOLANT -> PidDecoder.decode(Metric.COOLANT, d)
            RPM -> PidDecoder.decode(Metric.RPM, d)
            SPEED -> PidDecoder.decode(Metric.SPEED, d)
            INTAKE_TEMP -> PidDecoder.decode(Metric.INTAKE_TEMP, d)
            OIL_TEMP -> PidDecoder.decode(Metric.OIL_TEMP, d)
            STFT_B1, LTFT_B1 -> d[0] * 100.0 / 128.0 - 100.0
            MAP, BAROMETRIC -> d[0].toDouble()
            TIMING_ADVANCE -> d[0] / 2.0 - 64.0
            MAF -> (256.0 * d[0] + d[1]) / 100.0
            THROTTLE -> d[0] * 100.0 / 255.0
            RUN_TIME -> 256.0 * d[0] + d[1]
            AMBIENT_TEMP -> d[0] - 40.0
        }
    }
}

object StandardPids {

    /** Bitmaps de soporte que se consultan: 0100, 0120, 0140 y 0160. */
    val BITMAP_BASES = listOf(0x00, 0x20, 0x40, 0x60)

    /**
     * Lista cerrada de los comandos de lectura nuevos de esta ruta: los PID de arriba, bitmaps, 0101,
     * DTC (03, 07, 0A) y freeze frame (02 PID 00). Escrita a mano a proposito para auditarla de un vistazo.
     */
    val AUTHORIZED_COMMANDS: Set<String> = setOf(
        "0100", "0120", "0140", "0160", "0101",
        "0106", "0107", "010B", "010E", "010F", "0110", "011F", "0133", "0146", "015C",
        "03", "07", "0A",
        "020200", "020400", "020500", "020600", "020700", "020C00", "020D00", "021100",
    )

    /** Valor del PID en modo 01: la primera ECU con longitud exacta. Null ante error, otro modo/PID o basura. */
    fun decode(pid: StandardPid, response: ElmResponse): Double? {
        if (response !is ElmResponse.Ok) return null
        return Elm327Parser.allPayloads(response.lines, 0x01, pid.pid).firstNotNullOfOrNull { pid.decode(it) }
    }

    /** PIDs que declara el bitmap [base] (0x00, 0x20, 0x40, 0x60), union de todas las ECUs que contestan. */
    fun supported(base: Int, response: ElmResponse): Set<Int> {
        require(base in BITMAP_BASES) { "Bitmap no valido: %02X".format(base) }
        if (response !is ElmResponse.Ok) return emptySet()
        return Elm327Parser.allPayloads(response.lines, 0x01, base)
            .filter { it.size == 4 }
            .flatMap { SupportedPids.fromBitmap(base, it) }
            .toSet()
    }

    /** Union de varios bitmaps: base -> respuesta. */
    fun supported(responses: Map<Int, ElmResponse>): Set<Int> =
        responses.flatMap { (base, r) -> supported(base, r) }.toSet()

    data class OptionalSupport(val ambientTemp: Boolean, val barometric: Boolean, val oilTemp: Boolean)

    /** Si el carro declara 0146, 0133 y 015C (este Mazda no declara ninguno en 0100). */
    fun optionalSupport(supported: Set<Int>) = OptionalSupport(
        ambientTemp = StandardPid.AMBIENT_TEMP.pid in supported,
        barometric = StandardPid.BAROMETRIC.pid in supported,
        oilTemp = StandardPid.OIL_TEMP.pid in supported,
    )
}

/** Un monitor de 0101: [complete] solo es true si ademas esta disponible. */
data class ReadinessMonitor(val name: String, val available: Boolean, val complete: Boolean)

/** 0101 de una ECU: MIL, cantidad de DTC confirmados y monitores. [raw] son los bytes A, B, C, D. */
data class MilStatus(
    val raw: List<Int>,
    val milOn: Boolean,
    val dtcCount: Int,
    val compressionIgnition: Boolean,
    val monitors: List<ReadinessMonitor>,
) {
    companion object {
        private val CONTINUOUS = listOf("Fallo de encendido", "Sistema de combustible", "Componentes")
        private val SPARK = listOf("Catalizador", "Catalizador calefactado", "Sistema evaporativo", "Aire secundario",
            "Refrigerante A/C", "Sensor de oxigeno", "Calefactor sensor de oxigeno", "EGR/VVT")
        private val COMPRESSION = listOf("Catalizador NMHC", "NOx/SCR", null, "Presion de sobrealimentacion", null,
            "Sensor de gases de escape", "Filtro de particulas", "EGR/VVT")

        /** Decodifica A B C D (J1979, PID 01). Null si no son 4 bytes. */
        fun decode(d: IntArray): MilStatus? {
            if (d.size != 4) return null
            val (a, b, c, e) = d
            val ci = b and 0x08 != 0
            fun mon(name: String, avail: Int, availBit: Int, inc: Int, incBit: Int): ReadinessMonitor {
                val available = avail and (1 shl availBit) != 0
                return ReadinessMonitor(name, available, available && inc and (1 shl incBit) == 0)
            }
            val continuous = CONTINUOUS.mapIndexed { i, n -> mon(n, b, i, b, i + 4) }
            val nonContinuous = (if (ci) COMPRESSION else SPARK).mapIndexedNotNull { i, n -> n?.let { mon(it, c, i, e, i) } }
            return MilStatus(d.toList(), a and 0x80 != 0, a and 0x7F, ci, continuous + nonContinuous)
        }

        /** Una entrada por ECU que contesto 0101 (PCM y TCM contestan cada una la suya). */
        fun fromResponse(response: ElmResponse): List<MilStatus> =
            if (response !is ElmResponse.Ok) emptyList()
            else Elm327Parser.allPayloads(response.lines, 0x01, 0x01).mapNotNull { decode(it) }
    }
}
