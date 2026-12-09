package com.thermoguard.obd.core.obd

import com.thermoguard.obd.core.obd.lab.MazdaLabCatalog
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Cliente ELM327 estrictamente de lectura. Un solo comando a la vez (Mutex): envia, espera el
 * prompt '>' y devuelve la respuesta interpretada. Si un comando vence, se resincroniza antes
 * del siguiente para no mezclar respuestas tardias.
 */
class Elm327Client(
    private val transport: ObdTransport,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var needsResync = false

    /** Latencia media (EMA) de los comandos de modo 01, para adaptar el sondeo. */
    @Volatile var avgLatencyMs: Double = 150.0
        private set

    var isCan: Boolean = true
        private set

    /** Lectura cruda (incluye RX parcial) de los ultimos comandos, para diagnostico. */
    @Volatile var lastRaw: String = ""
        private set

    /** Protocolo CAN de 11 bits (6 u 8): el unico en el que se cambia la cabecera para leer el ATF. */
    var is11BitCan: Boolean = false
        private set

    /** Quedo una cabecera fisica puesta (fallo al restaurar): se restaura antes del proximo comando. */
    private var headerDirty = false

    /** Quedaron las cabeceras CAN visibles (ATH1): se apagan antes del proximo comando. */
    private var headersShown = false

    @Throws(IOException::class)
    suspend fun command(cmd: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): ElmResponse = mutex.withLock {
        restoreHeaderIfNeeded()
        exec(cmd, timeoutMs)
    }

    /**
     * Lee un DID de modo 22 dirigido a [header] (7E0 o 7E1) y restaura la cabecera funcional 7DF,
     * todo bajo el mismo lock para que ninguna consulta de modo 01 salga hacia el modulo equivocado.
     */
    @Throws(IOException::class)
    suspend fun readDid(header: String, cmd: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): ElmResponse = mutex.withLock {
        check(is11BitCan) { "Cabeceras fisicas solo en CAN de 11 bits" }
        restoreHeaderIfNeeded()
        val h = exec("ATSH$header", timeoutMs)
        if (h !is ElmResponse.Ok) return@withLock h
        headerDirty = true
        val r = exec(cmd, timeoutMs)
        restoreHeaderIfNeeded()
        r
    }

    /**
     * Consulta experimental del laboratorio: ATH1 (para ver que ID responde), cabecera fisica [requestHeader]
     * si no es null (solo CAN de 11 bits) y los [commands]. Pase lo que pase (error, timeout, excepcion o
     * cancelacion), el finally vuelve a ATH0 y a la cabecera funcional 7DF bajo el mismo lock, asi el sondeo
     * normal nunca ve cabeceras. Si la restauracion falla, se reintenta antes del proximo comando.
     * No toca ATCRA/ATAR: el parser filtra por la cabecera de respuesta esperada.
     * Devuelve un intercambio por comando, con la respuesta original; si ATH1 o ATSH fallan, ese error.
     */
    @Throws(IOException::class)
    suspend fun experimental(requestHeader: String?, commands: List<String>, timeoutMs: Long = DEFAULT_TIMEOUT_MS): List<RawExchange> = mutex.withLock {
        if (requestHeader != null) check(is11BitCan) { "Cabeceras fisicas solo en CAN de 11 bits" }
        commands.forEach { require(isReadOnly(it)) { "Comando no permitido (solo lectura): $it" } }
        try {
            restoreHeaderIfNeeded()
            headersShown = true
            val setup = mutableListOf(exchange("ATH1", timeoutMs))
            if (requestHeader != null && setup.last().response is ElmResponse.Ok) {
                headerDirty = true
                setup += exchange("ATSH$requestHeader", timeoutMs)
            }
            val failed = setup.firstOrNull { it.response !is ElmResponse.Ok }
            if (failed != null) {
                val err = failed.response as? ElmResponse.Error ?: ElmResponse.Error(ElmError.GENERIC_ERROR, failed.raw)
                return@withLock commands.map { RawExchange(it, err, "${failed.command}: ${failed.raw}", failed.at) }
            }
            commands.map { exchange(it, timeoutMs) }
        } finally {
            withContext(NonCancellable) { restoreHeaderIfNeeded() }
        }
    }

    private suspend fun exchange(cmd: String, timeoutMs: Long): RawExchange {
        val r = exec(cmd, timeoutMs)
        return RawExchange(cmd, r, lastRaw, clock())
    }

    /** Prueba el DID del ATF en el TCM (7E1) y luego en el PCM (7E0). Devuelve la cabecera que dio un valor valido. */
    @Throws(IOException::class)
    suspend fun probeAtf(): String? {
        if (!is11BitCan) return null
        for (h in ATF_HEADERS) {
            if (PidDecoder.decodeResponse(Metric.ATF_TEMP, readDid(h, Metric.ATF_DID_COMMAND, 1500)) != null) return h
        }
        return null
    }

    private suspend fun restoreHeaderIfNeeded() {
        if (headersShown && exec("ATH0", DEFAULT_TIMEOUT_MS) is ElmResponse.Ok) headersShown = false
        if (headerDirty && exec("ATSH7DF", DEFAULT_TIMEOUT_MS) is ElmResponse.Ok) headerDirty = false
    }

    private suspend fun exec(cmd: String, timeoutMs: Long): ElmResponse {
        require(isReadOnly(cmd)) { "Comando no permitido (solo lectura): $cmd" }
        if (needsResync) resync()
        discardPending()
        val start = clock()
        transport.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        val raw = readUntilPrompt(timeoutMs)
        if (raw == null) {
            needsResync = true
            return ElmResponse.Error(ElmError.TIMEOUT, lastRaw)
        }
        lastRaw = raw
        if (cmd.startsWith("01")) {
            val elapsed = (clock() - start).toDouble()
            avgLatencyMs = avgLatencyMs * 0.8 + elapsed * 0.2
        }
        return Elm327Parser.parse(raw, cmd)
    }

    /**
     * Secuencia de inicializacion. Devuelve true si la ECU respondio a 0100.
     * ATZ puede tardar (reinicio del adaptador), por eso su timeout es mayor.
     */
    @Throws(IOException::class)
    suspend fun initialize(): InitResult {
        mutex.withLock { drain(300) }
        command("ATZ", 4000)
        command("ATE0")
        command("ATL0")
        command("ATS0")
        command("ATH0")
        command("ATSP0")
        // La primera consulta tras ATSP0 dispara la busqueda de protocolo: puede tardar varios segundos.
        val r = command("0100", 10_000)
        val proto = command("ATDPN")
        if (proto is ElmResponse.Ok) {
            val p = proto.lines.first().uppercase().removePrefix("A")
            isCan = p.firstOrNull() in listOf('6', '7', '8', '9')
            is11BitCan = p.firstOrNull() in listOf('6', '8')
        }
        return if (r is ElmResponse.Ok && Elm327Parser.payload(r.lines, 1, 0) != null) {
            InitResult(ecuResponded = true, firstBitmap = r)
        } else {
            InitResult(ecuResponded = false, error = (r as? ElmResponse.Error)?.error)
        }
    }

    /** Detecta PIDs soportados siguiendo la cadena de bitmaps 0100, 0120, ... solo si estan soportados. */
    @Throws(IOException::class)
    suspend fun detectSupportedPids(first: ElmResponse? = null): Set<Int> {
        val supported = mutableSetOf<Int>()
        for (base in SupportedPids.bitmapPids) {
            if (base != 0 && base !in supported) break
            val r = if (base == 0 && first != null) first else command("01%02X".format(base), 3000)
            if (r !is ElmResponse.Ok) break
            Elm327Parser.allPayloads(r.lines, 1, base).forEach { supported += SupportedPids.fromBitmap(base, it) }
        }
        return supported
    }

    private suspend fun readUntilPrompt(timeoutMs: Long): String? {
        val sb = StringBuilder()
        val deadline = clock() + timeoutMs
        while (true) {
            val remaining = deadline - clock()
            if (remaining <= 0) {
                lastRaw = sb.toString()
                return null
            }
            val chunk = transport.read(minOf(remaining, 200))
            if (chunk.isNotEmpty()) {
                // Algunos clones mandan bytes nulos: se ignoran.
                sb.append(String(chunk, Charsets.US_ASCII).replace("\u0000", ""))
                val p = sb.indexOf(">")
                if (p >= 0) return sb.substring(0, p)
            }
        }
    }

    /**
     * Descarta bytes que llegaron despues del ultimo prompt (un '>' duplicado de un clon, una
     * respuesta tardia): si se leyeran como respuesta del comando nuevo, todas las respuestas
     * siguientes quedarian corridas una posicion.
     */
    private suspend fun discardPending() {
        repeat(32) { if (transport.read(1).isEmpty()) return }
    }

    /** Tras un timeout: descarta lo pendiente y fuerza un prompt nuevo. */
    private suspend fun resync() {
        if (drain(400)) { needsResync = false; return }
        transport.write("\r".toByteArray(Charsets.US_ASCII))
        needsResync = !drain(1500)
    }

    /** Lee y descarta hasta ver '>' o vencer. Devuelve true si vio el prompt. */
    private suspend fun drain(timeoutMs: Long): Boolean {
        val deadline = clock() + timeoutMs
        var seenPrompt = false
        while (clock() < deadline) {
            val chunk = transport.read(minOf(100, deadline - clock()).coerceAtLeast(1))
            if (chunk.isEmpty()) { if (seenPrompt) return true; continue }
            if (String(chunk, Charsets.US_ASCII).contains('>')) seenPrompt = true
        }
        return seenPrompt
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 2000L

        val ATF_HEADERS = listOf("7E1", "7E0")

        /**
         * Lista cerrada: configuracion AT de lectura, modos 01, 03 y 07, tres PID de identificacion de modo 09
         * (calibracion, CVN y nombre de ECU; no el VIN) y los DID de modo 22 del catalogo del laboratorio.
         * Las cabeceras solo eligen a que modulo se pregunta (7DF funcional, 7E0 PCM, 7E1 TCM). ATH1 solo lo
         * manda [experimental], que siempre restaura ATH0. Nada de 04, 10, 11, 14, 27, 2E, 2F, 31, 34-37, 3D
         * ni ATCV, y ningun DID fuera del catalogo.
         */
        fun isReadOnly(cmd: String): Boolean {
            val c = cmd.trim().uppercase().replace(" ", "")
            return c in setOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATH1", "ATSP0", "ATRV", "ATDP", "ATDPN", "ATI",
                "ATSH7DF", "ATSH7E0", "ATSH7E1", Metric.ATF_DID_COMMAND, "0904", "0906", "090A") ||
                c in MazdaLabCatalog.commands ||
                // Ruta: PIDs estandar, bitmaps, 0101, DTC 03/07/0A y freeze frame (lista auditada en StandardPids), y el
                // temporizado adaptativo del adaptador (ATAT1 normal, ATAT2 agresivo) para la rafaga.
                c in StandardPids.AUTHORIZED_COMMANDS || c == "ATAT1" || c == "ATAT2" ||
                (c.startsWith("01") && c.length == 4) || c == "03" || c == "07"
        }
    }
}

/** Un comando y su respuesta: interpretada y original (todo lo recibido hasta el prompt). */
data class RawExchange(val command: String, val response: ElmResponse, val raw: String, val at: Long)

data class InitResult(
    val ecuResponded: Boolean,
    val firstBitmap: ElmResponse? = null,
    val error: ElmError? = null,
)
