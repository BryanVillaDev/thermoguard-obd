package com.thermoguard.obd.core.obd

import kotlinx.coroutines.delay

/**
 * Vehiculo de demostracion para la app de taller y las pruebas: un ELM327 sobre CAN 11 bits (ATS0, ATH0)
 * con un Mazda 3 2013 ficticio. Escaneo previo: P0128 y P0171, catalizador y EVAP incompletos, una prueba
 * de modo 06 fuera de limite. A partir del segundo escaneo simula la prueba de ruta ya hecha: P0171 se
 * borra solo, el catalizador completa y la prueba de modo 06 pasa.
 */
class DemoVehicleTransport(private val latencyMs: Long = 40) : ObdTransport {
    override val isSimulated = true

    private val out = ArrayDeque<Byte>()
    private var scans = 0

    private val after get() = scans >= 2

    override suspend fun open() {}

    override suspend fun write(data: ByteArray) {
        val cmd = String(data, Charsets.US_ASCII).trim().uppercase()
        if (cmd == "ATI") scans++ // ATI abre cada escaneo (initialize usa ATZ)
        val body = respond(cmd) ?: "NO DATA"
        delay(latencyMs)
        (body.replace("\n", "\r") + "\r\r>").toByteArray(Charsets.US_ASCII).forEach { out.addLast(it) }
    }

    override suspend fun read(timeoutMs: Long): ByteArray {
        if (out.isEmpty()) { delay(minOf(timeoutMs, 20)); return ByteArray(0) }
        val n = minOf(out.size, 64)
        return ByteArray(n) { out.removeFirst() }
    }

    override fun close() {}

    private fun respond(cmd: String): String? = when {
        cmd == "ATZ" || cmd == "ATI" -> "ELM327 v1.5"
        cmd.startsWith("AT") && cmd != "ATDPN" && cmd != "ATRV" -> "OK"
        cmd == "ATDPN" -> "A6"
        cmd == "ATRV" -> "14.1V"
        cmd == "0100" -> "4100BE3F8003"
        cmd == "0120" -> "412080000000"
        cmd == "0101" -> if (after) "410181076504" else "410182076505"
        cmd == "0105" -> "41055A"
        cmd == "010C" -> "410C0D48"
        cmd == "010D" -> "410D00"
        cmd == "03" -> if (after) "4301 0128" else "4302 0128 0171"
        cmd == "07" -> if (after) "4700" else "4701 0171"
        cmd == "0A" -> "4A01 0128"
        cmd == "0900" -> "490050400000"
        cmd == "0902" -> isoTp("490201" + ascii("JM1BL1H58D1712345"))
        cmd == "090A" -> isoTp("490A01" + ascii("ECM") + "00" + ascii("-EngineControl") + "0000")
        cmd == "020000" -> "4200007E1A0000"
        cmd == "020200" -> "4202000128"
        cmd == "020300" -> "4203000200"
        cmd == "020400" -> "42040040"
        cmd == "020500" -> "42050066"
        cmd == "020600" -> "42060088"
        cmd == "020700" -> "4207008F"
        cmd == "020C00" -> "420C000D48"
        cmd == "020D00" -> "420D0000"
        cmd == "020F00" -> "420F0044"
        cmd == "0600" -> "460080000001"
        cmd == "0620" -> "462080000000"
        // Sonda B1S1: voltaje OK; tiempo de respuesta 120 sobre maximo 100 antes, 85 despues.
        cmd == "0601" -> isoTp("4601010A01C2000003E8" + "011010" + (if (after) "0055" else "0078") + "00000064")
        cmd == "0621" -> isoTp("4621820100640000012C")
        else -> null
    }

    private fun ascii(s: String) = s.map { "%02X".format(it.code) }.joinToString("")

    /** Formatea como lo muestra un ELM327 con ATS0/ATH0: longitud, trama 0 de 6 bytes, siguientes de 7 con relleno. */
    private fun isoTp(hex: String): String {
        val bytes = hex.chunked(2)
        if (bytes.size <= 7) return hex
        val lines = mutableListOf("%03X".format(bytes.size), "0:" + bytes.take(6).joinToString(""))
        var i = 6
        var n = 1
        while (i < bytes.size) {
            val frame = bytes.drop(i).take(7)
            lines += "%X:".format(n % 16) + (frame + List(7 - frame.size) { "00" }).joinToString("")
            i += 7
            n++
        }
        return lines.joinToString("\n")
    }
}
