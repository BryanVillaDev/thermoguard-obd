package com.thermoguard.obd.simulation

import com.thermoguard.obd.core.obd.ObdTransport
import kotlinx.coroutines.delay
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Emula el flujo de bytes de un ELM327 sobre el [SimulatedVehicle]. Siempre responde sin
 * espacios (como tras ATS0); el eco se emula hasta ATE0. Se crea uno por intento de conexion.
 */
class MockObdTransport(private val vehicle: SimulatedVehicle) : ObdTransport {

    override val isSimulated = true

    private class Chunk(var waitMs: Long, val bytes: ByteArray)

    private val pending = ArrayDeque<Chunk>()
    private val rnd = Random(vehicle.scenario.ordinal + 17)
    @Volatile private var opened = false
    private var echo = true
    private var searched = false
    private var replies = 0
    private var header = "7DF"
    /** ATH1: las respuestas del laboratorio llevan cabecera CAN y PCI, como un ELM327 real. */
    private var headers = false

    override suspend fun open() {
        if (vehicle.isLinkDown) throw IOException("Simulated Bluetooth link down")
        opened = true
    }

    override suspend fun write(data: ByteArray) {
        checkLink()
        val cmd = String(data, Charsets.US_ASCII).trim().uppercase().replace(" ", "")
        val (text, latency) = respond(cmd)
        val full = ((if (echo && cmd.isNotEmpty()) "$cmd\r" else "") + text + "\r\r>").toByteArray(Charsets.US_ASCII)
        // Una de cada dos respuestas llega en dos trozos, como por Bluetooth real.
        if (replies++ % 2 == 1 && full.size > 4) {
            val cut = full.size / 2
            pending.addLast(Chunk(latency, full.copyOfRange(0, cut)))
            pending.addLast(Chunk(10, full.copyOfRange(cut, full.size)))
        } else {
            pending.addLast(Chunk(latency, full))
        }
    }

    override suspend fun read(timeoutMs: Long): ByteArray {
        checkLink()
        val head = pending.firstOrNull()
        if (head == null || head.waitMs > timeoutMs) {
            delay(timeoutMs)
            head?.let { it.waitMs -= timeoutMs }
            checkLink()
            return ByteArray(0)
        }
        delay(head.waitMs)
        pending.removeFirst()
        checkLink()
        return head.bytes
    }

    override fun close() {
        opened = false
        pending.clear()
    }

    private fun checkLink() {
        if (!opened) throw IOException("Simulated transport closed")
        if (vehicle.isLinkDown) throw IOException("Simulated Bluetooth link down")
    }

    /** Texto de respuesta (sin el prompt) y latencia en ms. */
    private fun respond(cmd: String): Pair<String, Long> {
        val latency = rnd.nextLong(30, 121)
        return when {
            cmd.isEmpty() -> "" to latency
            cmd == "ATZ" -> { echo = true; searched = false; header = "7DF"; headers = false; "\r\rELM327 v1.5" to 600L }
            cmd == "ATI" -> "ELM327 v1.5" to latency
            cmd == "ATE0" -> { echo = false; "OK" to latency }
            cmd == "ATE1" -> { echo = true; "OK" to latency }
            cmd == "ATSP0" -> { searched = false; "OK" to latency }
            cmd == "ATH1" -> { headers = true; "OK" to latency }
            cmd == "ATH0" -> { headers = false; "OK" to latency }
            cmd == "ATDP" -> "AUTO, ISO 15765-4 (CAN 11/500)" to latency
            cmd in setOf("ATL0", "ATL1", "ATS0", "ATS1") -> "OK" to latency
            cmd == "ATRV" -> String.format(Locale.US, "%.1fV", vehicle.adapterVoltage) to latency
            cmd == "ATDPN" -> "A6" to latency
            cmd.startsWith("ATSH") -> { header = cmd.removePrefix("ATSH"); "OK" to latency }
            headers -> ecuOr(lab(cmd)) to latency
            // El ATF solo lo contesta el TCM (7E1), como se espera en la caja FS5A-EL.
            cmd == "221E1C" -> ecuOr(if (header == "7E1") vehicle.atfC?.let { "621E1C" + word(it * 16) } ?: "NO DATA" else "NO DATA") to latency
            cmd == "2203B9" -> ecuOr(if (header == "7E0") vehicle.fanDutyPct?.let { "6203B9" + word(it * 13107 / 40) } ?: "7F2231" else "NO DATA") to latency
            cmd == "22099B" -> ecuOr(if (header == "7E0") vehicle.acOn?.let { "62099B" + if (it) "0100" else "0000" } ?: "7F2231" else "NO DATA") to latency
            cmd == "03" -> ecuOr(if (vehicle.storedDtcs.isEmpty()) "4300" else "43" + hex(vehicle.storedDtcs.size) + vehicle.storedDtcs.joinToString("") { dtcHex(it) }) to latency
            cmd == "07" -> ecuOr("4700") to latency
            cmd.length == 4 && cmd.startsWith("01") && cmd.substring(2).toIntOrNull(16) != null -> {
                // La primera consulta tras ATSP0 hace la busqueda de protocolo.
                val prefix = if (searched) "" else "SEARCHING...\r"
                val wait = if (searched) latency else 800L
                searched = true
                prefix + ecuOr(mode01(cmd.substring(2).toInt(16))) to wait
            }
            else -> "?" to latency
        }
    }

    /**
     * Respuestas con ATH1 para el laboratorio. Valores de demostracion, no de un Mazda real: la PCM contesta
     * 16E9 y 16E8, 03B9 y 099B solo en los escenarios del ventilador (si no, 7F 22 31) y el TCM contesta 1E1C (como la lectura del ATF).
     */
    private fun lab(cmd: String): String {
        fun pcm(vararg b: Int) = isoTp("7E8", b.toList())
        val ascii = { s: String, n: Int -> s.padEnd(n, '\u0000').take(n).map { it.code } }
        return when (cmd) {
            "0100" -> pcm(0x41, 0x00, 0xBE, 0x3F, 0xA8, 0x13)
            "0904" -> isoTp("7E8", listOf(0x49, 0x04, 0x01) + ascii("SIMCAL-LF-0000", 16))
            "0906" -> pcm(0x49, 0x06, 0x01, 0x12, 0x34, 0xAB, 0xCD)
            "090A" -> isoTp("7E8", listOf(0x49, 0x0A, 0x01) + ascii("ECM-EngineControl", 20))
            "2216E9" -> if (header == "7E0") pcm(0x62, 0x16, 0xE9, *wordBytes(vehicle.adapterVoltage * 8)) else "NO DATA"
            "2216E8" -> if (header == "7E0") pcm(0x62, 0x16, 0xE8, *wordBytes(42.0 * 65535 / 200)) else "NO DATA"
            "221E1C" -> if (header == "7E1") vehicle.atfC?.let { isoTp("7E9", listOf(0x62, 0x1E, 0x1C) + wordBytes(it * 16).toList()) } ?: "NO DATA" else "NO DATA"
            "2203B9" -> if (header == "7E0") vehicle.fanDutyPct?.let { pcm(0x62, 0x03, 0xB9, *wordBytes(it * 13107 / 40)) } ?: pcm(0x7F, 0x22, 0x31) else "NO DATA"
            "22099B" -> if (header == "7E0") vehicle.acOn?.let { pcm(0x62, 0x09, 0x9B, if (it) 1 else 0, 0) } ?: pcm(0x7F, 0x22, 0x31) else "NO DATA"
            "0167" -> "NO DATA"
            else -> if (header == "7E0" && cmd.startsWith("22")) pcm(0x7F, 0x22, 0x31) else "NO DATA"
        }
    }

    private fun wordBytes(v: Double): IntArray = v.roundToInt().coerceIn(0, 0xFFFF).let { intArrayOf(it shr 8, it and 0xFF) }

    /** Tramas ISO-TP como las imprime el ELM327 con ATH1 y ATS0: trama unica, o primera y consecutivas. */
    private fun isoTp(id: String, data: List<Int>): String {
        fun line(bytes: List<Int>) = id + bytes.joinToString("") { hex(it) }
        if (data.size <= 7) return line(listOf(data.size) + data)
        val out = mutableListOf(line(listOf(0x10 or (data.size shr 8), data.size and 0xFF) + data.take(6)))
        data.drop(6).chunked(7).forEachIndexed { i, c -> out += line(listOf(0x20 or ((i + 1) and 0xF)) + c) }
        return out.joinToString("\r")
    }

    private fun ecuOr(answer: String): String = if (vehicle.ecuResponds) answer else "UNABLE TO CONNECT"

    private fun mode01(pid: Int): String {
        val supported = vehicle.supportedPids
        if (pid % 0x20 == 0) {
            if (pid != 0 && pid !in supported) return "NO DATA"
            var bits = 0L
            for (p in supported) if (p in pid + 1..pid + 32) bits = bits or (1L shl (32 - (p - pid)))
            return "41" + hex(pid) + "%08X".format(bits)
        }
        if (pid !in supported) return "NO DATA"
        val data = when (pid) {
            0x05 -> vehicle.coolantC?.let { temp(it) }
            0x0F -> vehicle.intakeC?.let { temp(it) }
            0x5C -> vehicle.oilC?.let { temp(it) }
            0x0C -> vehicle.rpm?.let { word(it * 4) }
            0x0D -> vehicle.speedKmh?.let { hex(it.roundToInt().coerceIn(0, 255)) }
            0x04 -> vehicle.engineLoadPct?.let { hex((it * 255 / 100).roundToInt().coerceIn(0, 255)) }
            0x42 -> vehicle.ecuVoltage?.let { word(it * 1000) }
            0x31 -> word(vehicle.distanceSinceClearKm())
            else -> null
        } ?: return "NO DATA"
        return "41" + hex(pid) + data
    }

    private fun temp(c: Double) = hex((c + 40).roundToInt().coerceIn(0, 255))

    private fun word(v: Double): String = "%04X".format(v.roundToInt().coerceIn(0, 0xFFFF))

    private fun hex(b: Int) = "%02X".format(b)

    /** "P0217" -> "0217": inverso de DtcDecoder.decode. */
    private fun dtcHex(code: String): String {
        val a = ("PCBU".indexOf(code[0]) shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        return hex(a) + code.substring(3)
    }
}
