package com.thermoguard.obd.core.obd.lab

/**
 * Modulo y direccionamiento fisico en CAN de 11 bits (ISO 15765-4): cabecera de solicitud y de respuesta.
 * Solo se usan si la identificacion vio responder al modulo (o el ATF ya contesto por esa cabecera).
 */
enum class LabEcu(val label: String, val requestHeader: String, val responseHeader: String) {
    PCM("PCM", "7E0", "7E8"),
    TCM("TCM", "7E1", "7E9"),
}

/** Una senal de la respuesta, tal como la define OBDb: bytes o bits, escala, offset, signo, unidad y rango. */
data class LabSignal(
    val id: String,
    val label: String,
    /** Posicion en el payload (tras 62 DID o 41 PID). */
    val position: String,
    val formula: String,
    val unit: String,
    val min: Double,
    val max: Double,
    /** Null si el payload no alcanza (o, en 0167, si la ECU dice que el sensor no existe). */
    val decode: (IntArray) -> Double?,
)

/**
 * Candidato experimental: un comando de lectura (modo 22 o 01) dirigido a un modulo. Que responda no prueba
 * ni su significado ni su formula en este vehiculo.
 */
data class LabCandidate(
    val key: String,
    val name: String,
    val ecu: LabEcu,
    /** 0x22 (lectura por identificador) o 0x01 (PID estandar). */
    val service: Int,
    val id: Int,
    /** Bytes minimos del payload para decodificar. */
    val minPayload: Int,
    val signals: List<LabSignal>,
    /** Archivo y lineas de la definicion original. */
    val source: String,
    /** Filtro de anos del signalset de OBDb, tal cual. */
    val obdbFilter: String,
    /** Lo que dicen las pruebas de OBDb de los anos del BL (2010 a 2013). No dicen motor ni mercado. */
    val blEvidence: String,
    val note: String = "",
    /** PID de modo 01 que debe aparecer en los bitmaps de soporte antes de consultarlo. */
    val requiresSupportedPid: Int? = null,
) {
    val command: String get() = if (service == 0x22) "22%04X".format(id) else "01%02X".format(id)

    /** Inicio de la respuesta positiva: 62 DIDhi DIDlo, o 41 PID. */
    val positivePrefix: IntArray get() = if (service == 0x22) intArrayOf(0x62, id shr 8, id and 0xFF) else intArrayOf(0x41, id)

    /** Fuera de la generacion BL segun el filtro de OBDb: se consulta igual (es lectura), pero se advierte. */
    val outsideBlGeneration: Boolean get() = obdbFilter.startsWith("from 2019") || obdbFilter.startsWith("to 2009")
}

object Decode {
    fun u8(d: IntArray, i: Int = 0): Double? = d.getOrNull(i)?.toDouble()
    fun u16(d: IntArray, i: Int = 0): Double? = if (d.size >= i + 2) (d[i] * 256 + d[i + 1]).toDouble() else null
    fun s16(d: IntArray, i: Int = 0): Double? = if (d.size >= i + 2) ((d[i].toByte().toInt() shl 8) or d[i + 1]).toDouble() else null

    /** Bit por indice "bix" de OBDb: 0 es el bit mas significativo del primer byte (bix 5 = mascara 0x04). */
    fun bit(d: IntArray, bix: Int): Double? = d.getOrNull(bix / 8)?.let { ((it shr (7 - bix % 8)) and 1).toDouble() }
}

object MazdaLabCatalog {
    const val OBDB_REPO = "https://github.com/OBDb/Mazda-3"
    const val OBDB_COMMIT = "17b81f18ef8f5f7b7b154da8bee91fffd164432a"
    const val OBDB_LICENSE = "CC BY-SA 4.0"
    private const val SIGNALSET = "$OBDB_REPO/blob/$OBDB_COMMIT/signalsets/v3/default.json"
    private const val TESTS = "$OBDB_REPO/blob/$OBDB_COMMIT/tests/test_cases"

    private fun src(lines: String) = "$SIGNALSET#L" + lines.replace("-", "-L")

    private fun bitSignal(id: String, label: String, bix: Int) = LabSignal(
        id, label, "byte A, bix $bix de OBDb (máscara 0x%02X)".format(0x80 shr bix), "bit (0 apagado, 1 encendido)", "on/off", 0.0, 1.0,
    ) { Decode.bit(it, bix) }

    private val tft = LabSignal("TFT", "Temperatura del aceite de la caja (TFT)", "bytes A-B, 16 bits con signo",
        "int16BE / 16", "°C", -500.0, 500.0) { d -> Decode.s16(d)?.let { it / 16.0 } }

    private val tftAlt = LabSignal("TFT_ALT", "Temperatura de la caja, variante", "byte A",
        "A × 42 / 25 − 57", "°F", -57.0, 371.4) { d -> Decode.u8(d)?.let { it * 42.0 / 25.0 - 57.0 } }

    private const val BL_2011_2012_NEG = "En las pruebas OBDb 2011 y 2012 (BL) figura como no soportado."

    val candidates: List<LabCandidate> = listOf(
        LabCandidate(
            "PCM_03B9", "Orden del electroventilador (FAN_DUTY)", LabEcu.PCM, 0x22, 0x03B9, 2,
            listOf(LabSignal("FAN_DUTY", "Ciclo de trabajo ordenado al electroventilador", "bytes A-B, 16 bits sin signo",
                "uint16BE × 40 / 13107", "%", 0.0, 200.0) { d -> Decode.u16(d)?.let { it * 40.0 / 13107.0 } }),
            src("366-369"), "from 2019 (BP); dbgfilter to 2019, 2022, from 2025",
            "Sin pruebas OBDb en 2010 a 2013: la definición es de la 4.ª generación (BP).",
            "Es la orden electrónica de la PCM, no las RPM físicas del ventilador.",
        ),
        LabCandidate(
            "PCM_16E9", "Voltaje de salida del generador (ALTT V)", LabEcu.PCM, 0x22, 0x16E9, 2,
            listOf(LabSignal("GEN_V", "Voltaje de salida del generador", "bytes A-B, 16 bits sin signo",
                "uint16BE / 8", "V", 0.0, 8191.875) { d -> Decode.u16(d)?.let { it / 8.0 } }),
            src("746-749"), "sin filtro (todas las generaciones); dbgfilter to 2006, 2008-2010, 2013, 2016, 2017, 2019, 2022, from 2026",
            "Soportado en las pruebas OBDb 2011 ($TESTS/2011/command_support.yaml#L122) y 2012 ($TESTS/2012/command_support.yaml#L107).",
            "Valor calculado por la PCM, distinto del voltaje en el borne.",
        ),
        LabCandidate(
            "PCM_16E8", "Campo del generador (ALTF)", LabEcu.PCM, 0x22, 0x16E8, 2,
            listOf(LabSignal("GEN_FC", "Duty de control de la bobina de campo del generador", "bytes A-B, 16 bits sin signo",
                "uint16BE × 200 / 65535", "%", 0.0, 200.0) { d -> Decode.u16(d)?.let { it * 200.0 / 65535.0 } }),
            src("742-745"), "sin filtro (todas las generaciones); dbgfilter to 2006, 2008-2010, 2013, 2016, 2017, 2019, 2022, from 2026",
            "Soportado en las pruebas OBDb 2011 ($TESTS/2011/command_support.yaml#L121) y 2012 ($TESTS/2012/command_support.yaml#L106).",
        ),
        LabCandidate(
            "PCM_1103", "Relés del electroventilador 1 y 2", LabEcu.PCM, 0x22, 0x1103, 1,
            listOf(bitSignal("FAN1_SW", "Control del relé del ventilador (FAN1)", 5), bitSignal("FAN2_SW", "Control del relé del ventilador (FAN2)", 4)),
            src("638-644"), "to 2009 (BK); dbgfilter to 2006, from 2008",
            "Filtrado a la 1.ª generación (BK). En la prueba OBDb 2011 (BL) no respondió ($TESTS/2011/command_support.yaml#L289).",
            "Estado del control del relé ordenado por la PCM, no confirma giro físico.",
        ),
        LabCandidate(
            "PCM_0967", "Relé del electroventilador 3", LabEcu.PCM, 0x22, 0x0967, 1,
            listOf(bitSignal("FAN3_SW", "Control del relé del ventilador (FAN3)", 5)),
            src("607-610"), "sin filtro; marcado dbg (en depuración) en OBDb",
            "$BL_2011_2012_NEG ($TESTS/2011/command_support.yaml#L283)",
        ),
        LabCandidate(
            "PCM_1104", "Interruptor de presión del A/C (AC_REQ)", LabEcu.PCM, 0x22, 0x1104, 1,
            listOf(bitSignal("AC_REQ_SW", "Interruptor de presión del refrigerante del A/C", 7)),
            src("645-648"), "to 2009 (BK); dbgfilter to 2006, from 2008",
            "Filtrado a la 1.ª generación (BK). En la prueba OBDb 2011 (BL) no respondió ($TESTS/2011/command_support.yaml#L290).",
            "OBDb lo nombra \"A/C refrigerant pressure switch\", no solicitud de A/C.",
        ),
        LabCandidate(
            "PCM_0968", "Testigo del generador (CHRGLP)", LabEcu.PCM, 0x22, 0x0968, 1,
            listOf(bitSignal("GEN_CHRGLP", "Testigo de carga del generador", 7)),
            src("611-614"), "to 2009 (BK); dbgfilter to 2006, from 2008",
            "Filtrado a la 1.ª generación (BK). En la prueba OBDb 2011 (BL) no respondió ($TESTS/2011/command_support.yaml#L284).",
        ),
        LabCandidate(
            "TCM_1E1C", "Temperatura del ATF en el TCM", LabEcu.TCM, 0x22, 0x1E1C, 2, listOf(tft),
            src("1051-1054"), "sin filtro; dbgfilter to 2010, 2013, 2016, 2017, 2019, 2022, from 2026",
            "Soportado en las pruebas OBDb 2011 ($TESTS/2011/command_support.yaml#L153) y 2012 ($TESTS/2012/command_support.yaml#L147).",
            "Misma fórmula que la lectura del ATF que la app ya hacía: (A con signo × 256 + B) / 16 = int16BE / 16.",
        ),
        LabCandidate(
            "PCM_1E1C", "Temperatura del ATF en la PCM", LabEcu.PCM, 0x22, 0x1E1C, 2, listOf(tft),
            src("827-830"), "sin filtro; dbgfilter to 2017, from 2019",
            "$BL_2011_2012_NEG ($TESTS/2011/command_support.yaml#L321)",
        ),
        LabCandidate(
            "TCM_17B3", "Temperatura de la caja, variante (TCM)", LabEcu.TCM, 0x22, 0x17B3, 1, listOf(tftAlt),
            src("1028-1031"), "sin filtro; marcado dbg (en depuración) en OBDb",
            "$BL_2011_2012_NEG ($TESTS/2011/command_support.yaml#L340)",
        ),
        LabCandidate(
            "PCM_17B3", "Temperatura de la caja, variante (PCM)", LabEcu.PCM, 0x22, 0x17B3, 1, listOf(tftAlt),
            src("775-778"), "sin filtro; marcado dbg (en depuración) en OBDb",
            "En la prueba OBDb 2012 (BL) figura como no soportado ($TESTS/2012/command_support.yaml#L264).",
        ),
        LabCandidate(
            "PCM_0167", "Refrigerante, sensores 1 y 2 (PID estándar 0167)", LabEcu.PCM, 0x01, 0x67, 3,
            listOf(
                LabSignal("ECT1", "Refrigerante, sensor 1", "byte B si bit 0 de A", "B − 40", "°C", -40.0, 215.0) { Ect67.sensor1(it) },
                LabSignal("ECT2", "Refrigerante, sensor 2", "byte C si bit 1 de A", "C − 40", "°C", -40.0, 215.0) { Ect67.sensor2(it) },
            ),
            "SAE J1979 (PID 0x67). No está en el signalset de OBDb Mazda-3.",
            "estándar: solo si 0167 aparece en el bitmap 0160",
            "Soportado en las pruebas OBDb 2011 ($TESTS/2011/command_support.yaml#L65), 2012 (#L61) y 2013 ($TESTS/2013/command_support.yaml#L48).",
            requiresSupportedPid = 0x67,
        ),
    )

    val byKey: Map<String, LabCandidate> = candidates.associateBy { it.key }

    /** Comandos que la lista blanca acepta por el laboratorio. */
    val commands: Set<String> = candidates.map { it.command }.toSet()
}

/** PID 0167: byte A dice que sensores existen (bit 0 = sensor 1, bit 1 = sensor 2); B y C son la temperatura + 40. */
object Ect67 {
    fun sensor1Available(d: IntArray) = d.isNotEmpty() && (d[0] and 0x01) != 0
    fun sensor2Available(d: IntArray) = d.isNotEmpty() && (d[0] and 0x02) != 0
    fun sensor1(d: IntArray): Double? = if (d.size >= 2 && sensor1Available(d)) d[1] - 40.0 else null
    fun sensor2(d: IntArray): Double? = if (d.size >= 3 && sensor2Available(d)) d[2] - 40.0 else null
}
