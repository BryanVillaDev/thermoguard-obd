package com.thermoguard.obd.core.obd

/** Freeze frame de modo 02: solicitudes `02 PID frame` y respuestas `42 PID frame datos`. */
object FreezeFrame {

    /** PID 02 de modo 02: el DTC que congelo el cuadro. */
    const val DTC_PID = 0x02

    /** PIDs del cuadro congelado que se leen, con la misma formula que en modo 01. */
    val PIDS = listOf(
        StandardPid.ENGINE_LOAD, StandardPid.COOLANT, StandardPid.STFT_B1, StandardPid.LTFT_B1,
        StandardPid.RPM, StandardPid.SPEED, StandardPid.THROTTLE,
    )

    fun request(pid: Int, frame: Int = 0): String = "02%02X%02X".format(pid, frame)

    /** 020200, 020400, ... en el orden en que conviene pedirlas (primero el DTC). */
    val REQUESTS: List<String> = (listOf(DTC_PID) + PIDS.map { it.pid }).map { request(it) }

    /** Valor de [pid] en el cuadro [frame]. Null ante error, otro modo/PID/cuadro o longitud distinta. */
    fun decode(pid: StandardPid, response: ElmResponse, frame: Int = 0): Double? =
        data(response, pid.pid, frame).firstNotNullOfOrNull { pid.decode(it) }

    /** DTC que causo el cuadro. Null si ninguna ECU tiene cuadro (0000) o la respuesta no es valida. */
    fun decodeDtc(response: ElmResponse, frame: Int = 0): String? =
        data(response, DTC_PID, frame).firstOrNull { it.size == 2 && (it[0] != 0 || it[1] != 0) }
            ?.let { DtcDecoder.decode(it[0], it[1]) }

    /** Bytes de datos tras 42 PID frame, uno por ECU. */
    private fun data(response: ElmResponse, pid: Int, frame: Int): List<IntArray> =
        if (response !is ElmResponse.Ok) emptyList()
        else Elm327Parser.allPayloads(response.lines, 0x02, pid)
            .filter { it.isNotEmpty() && it[0] == frame }
            .map { it.copyOfRange(1, it.size) }
}
