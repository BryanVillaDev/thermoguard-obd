package com.thermoguard.obd.core.obd

import java.io.IOException

/** Foto de diagnostico del vehiculo. Campo null = el vehiculo no lo soporta o no respondio (nunca 0). */
data class ScanResult(
    val at: Long,
    val protocol: String?,
    val adapter: String?,
    val vin: String?,
    val ecuName: String?,
    val readiness: Readiness?,
    val stored: List<String>,
    val pending: List<String>,
    /** null = el vehiculo no contesta modo 0A (comun antes de 2010). */
    val permanent: List<String>?,
    val freezeFrame: FreezeFrame?,
    /** null = sin modo 06 o protocolo no CAN (v1 solo lee el formato CAN). */
    val mode06: List<MonitorTest>?,
    /** Lo que fallo por el camino, para mostrarlo tal cual. */
    val notes: List<String>,
)

/**
 * Escaneo de taller de solo lectura (ADR 0006): identificacion, readiness, DTC almacenados, pendientes y
 * permanentes, freeze frame y modo 06. Usa un [Elm327Client] ya inicializado.
 */
class DiagnosticScanner(private val c: Elm327Client, private val clock: () -> Long = System::currentTimeMillis) {

    /** [onStep] recibe el paso en curso para mostrar progreso. */
    @Throws(IOException::class)
    suspend fun scan(supported01: Set<Int>, onStep: (String) -> Unit = {}): ScanResult {
        val notes = mutableListOf<String>()

        onStep("Identificando adaptador y protocolo")
        val adapter = (c.command("ATI") as? ElmResponse.Ok)?.lines?.lastOrNull()
        val protocol = (c.command("ATDPN") as? ElmResponse.Ok)?.lines?.firstOrNull()

        onStep("Leyendo VIN")
        val mode9 = bitmapChain("09", base = 0x00) { "09%02X".format(it) }
        val vin = if (0x02 in mode9 || mode9.isEmpty()) (c.command("0902", 5000) as? ElmResponse.Ok)?.let { Diagnostics.vin(it.lines) } else null
        if (vin == null) notes += "El vehículo no entregó el VIN (0902): escríbelo a mano."
        val ecuName = if (0x0A in mode9) (c.command("090A", 5000) as? ElmResponse.Ok)?.let { Diagnostics.mode9Text(it.lines, 0x0A) } else null

        onStep("Leyendo readiness")
        val readiness = if (0x01 in supported01) {
            (c.command("0101") as? ElmResponse.Ok)?.let { Elm327Parser.payload(it.lines, 1, 1) }?.let(Diagnostics::readiness)
        } else null

        onStep("Leyendo códigos")
        val stored = dtcs("03", 0x03, notes)
        val pending = dtcs("07", 0x07, notes)
        val permanentResp = c.command("0A", 5000)
        val permanent = when {
            permanentResp is ElmResponse.Ok -> DtcDecoder.parse(permanentResp.lines, 0x0A, c.isCan)
            permanentResp is ElmResponse.Error && permanentResp.error == ElmError.NO_DATA && c.isCan -> emptyList()
            else -> null
        }

        onStep("Leyendo freeze frame")
        val freezeFrame = readFreezeFrame()

        onStep("Leyendo pruebas de monitores (modo 06)")
        val mode06 = if (c.isCan) readMode06() else null

        return ScanResult(clock(), protocol, adapter, vin, ecuName, readiness, stored, pending, permanent, freezeFrame, mode06, notes)
    }

    private suspend fun dtcs(cmd: String, mode: Int, notes: MutableList<String>): List<String> =
        when (val r = c.command(cmd, 5000)) {
            is ElmResponse.Ok -> DtcDecoder.parse(r.lines, mode, c.isCan)
            is ElmResponse.Error -> {
                if (r.error != ElmError.NO_DATA) notes += "Modo $cmd: ${r.error}"
                emptyList()
            }
        }

    /** Sigue la cadena de bitmaps (00, 20, 40...) de un modo; vacio si el modo no responde. */
    private suspend fun bitmapChain(mode: String, base: Int, cmd: (Int) -> String): Set<Int> {
        val out = mutableSetOf<Int>()
        val respMode = mode.toInt(16) + 0x40
        var b = base
        while (b <= 0xE0) {
            if (b != base && b !in out) break
            val r = c.command(cmd(b), 3000) as? ElmResponse.Ok ?: break
            val bytes = Diagnostics.joinedBytes(r.lines)
            val i = (0 until bytes.size - 1).firstOrNull { bytes[it] == respMode && bytes[it + 1] == b } ?: break
            // Modo 02 lleva el numero de cuadro tras el PID.
            val skip = if (mode == "02") 3 else 2
            if (bytes.size < i + skip + 4) break
            out += SupportedPids.fromBitmap(b, bytes.copyOfRange(i + skip, i + skip + 4))
            b += 0x20
        }
        return out
    }

    private suspend fun readFreezeFrame(): FreezeFrame? {
        val supported = bitmapChain("02", base = 0x00) { "02%02X00".format(it) }
        if (supported.isEmpty()) return null
        val dtc = (c.command("020200") as? ElmResponse.Ok)
            ?.let { Elm327Parser.payloadAfter(it.lines, intArrayOf(0x42, 0x02, 0x00)) }
            ?.takeIf { it.size >= 2 && (it[0] != 0 || it[1] != 0) }
            ?.let { DtcDecoder.decode(it[0], it[1]) }
        val values = supported.filter { it != 0x02 && it % 0x20 != 0 }.sorted().mapNotNull { pid ->
            (c.command("02%02X00".format(pid)) as? ElmResponse.Ok)
                ?.let { Elm327Parser.payloadAfter(it.lines, intArrayOf(0x42, pid, 0x00)) }
                ?.let { Diagnostics.freezeFrameValue(pid, it) }
        }
        // Sin DTC que lo dispare, el cuadro no tiene datos utiles.
        return if (dtc == null && values.isEmpty()) null else FreezeFrame(dtc, values)
    }

    private suspend fun readMode06(): List<MonitorTest>? {
        val mids = bitmapChain("06", base = 0x00) { "06%02X".format(it) }.filter { it % 0x20 != 0 }
        if (mids.isEmpty()) return null
        return mids.sorted().flatMap { mid ->
            (c.command("06%02X".format(mid), 3000) as? ElmResponse.Ok)?.let { Mode06.parse(it.lines) }.orEmpty()
        }
    }
}

/** Que cambio entre el escaneo previo y el posterior. */
data class ScanDiff(
    val newCodes: List<String>,
    val clearedCodes: List<String>,
    val monitorsCompleted: List<String>,
    val monitorsNowIncomplete: List<String>,
    val testsNowFailing: List<MonitorTest>,
    val testsNowPassing: List<MonitorTest>,
) {
    val isEmpty get() = listOf(newCodes, clearedCodes, monitorsCompleted, monitorsNowIncomplete, testsNowFailing, testsNowPassing).all { it.isEmpty() }

    companion object {
        fun of(before: ScanResult, after: ScanResult): ScanDiff {
            fun codes(s: ScanResult) = (s.stored + s.pending + s.permanent.orEmpty()).toSet()
            val b = codes(before)
            val a = codes(after)
            val mb = before.readiness?.monitors.orEmpty().associate { it.name to it.complete }
            val ma = after.readiness?.monitors.orEmpty().associate { it.name to it.complete }
            fun key(t: MonitorTest) = Triple(t.mid, t.tid, t.uasid)
            val tb = before.mode06.orEmpty().associateBy(::key)
            val ta = after.mode06.orEmpty()
            return ScanDiff(
                newCodes = (a - b).sorted(),
                clearedCodes = (b - a).sorted(),
                monitorsCompleted = ma.filter { (n, done) -> done && mb[n] == false }.keys.sorted(),
                monitorsNowIncomplete = ma.filter { (n, done) -> !done && mb[n] == true }.keys.sorted(),
                testsNowFailing = ta.filter { !it.passed && tb[key(it)]?.passed == true },
                testsNowPassing = ta.filter { it.passed && tb[key(it)]?.passed == false },
            )
        }
    }
}
