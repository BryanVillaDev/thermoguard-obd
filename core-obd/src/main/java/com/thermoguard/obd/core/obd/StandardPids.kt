package com.thermoguard.obd.core.obd

/**
 * PID estandar SAE J1979 de modo 01 (vivo) y 02 (freeze frame): mismo formato de datos en ambos modos.
 * Formulas de la tabla publica de PID OBD-II; los no listados se muestran crudos, nunca se adivinan.
 */
object StandardPids {

    data class Def(val pid: Int, val name: String, val unit: String, val bytes: Int, val decode: (IntArray) -> Double)

    private fun a(d: IntArray) = d[0].toDouble()
    private fun ab(d: IntArray) = (256 * d[0] + d[1]).toDouble()
    private fun pct(d: IntArray) = d[0] * 100.0 / 255
    private fun trim(d: IntArray) = (d[0] - 128) * 100.0 / 128

    val all: List<Def> = listOf(
        Def(0x04, "Carga calculada", "%", 1, ::pct),
        Def(0x05, "Refrigerante", "°C", 1) { a(it) - 40 },
        Def(0x06, "STFT banco 1", "%", 1, ::trim),
        Def(0x07, "LTFT banco 1", "%", 1, ::trim),
        Def(0x08, "STFT banco 2", "%", 1, ::trim),
        Def(0x09, "LTFT banco 2", "%", 1, ::trim),
        Def(0x0A, "Presión de combustible", "kPa", 1) { a(it) * 3 },
        Def(0x0B, "MAP", "kPa", 1, ::a),
        Def(0x0C, "RPM", "rpm", 2) { ab(it) / 4 },
        Def(0x0D, "Velocidad", "km/h", 1, ::a),
        Def(0x0E, "Avance de encendido", "°", 1) { a(it) / 2 - 64 },
        Def(0x0F, "Temperatura de admisión (IAT)", "°C", 1) { a(it) - 40 },
        Def(0x10, "MAF", "g/s", 2) { ab(it) / 100 },
        Def(0x11, "Acelerador (TPS)", "%", 1, ::pct),
        Def(0x14, "Sonda O2 B1S1", "V", 1) { a(it) / 200 },
        Def(0x15, "Sonda O2 B1S2", "V", 1) { a(it) / 200 },
        Def(0x1F, "Tiempo desde el arranque", "s", 2, ::ab),
        Def(0x21, "Distancia con MIL encendida", "km", 2, ::ab),
        Def(0x2F, "Nivel de combustible", "%", 1, ::pct),
        Def(0x31, "Distancia desde borrado de códigos", "km", 2, ::ab),
        Def(0x33, "Presión barométrica", "kPa", 1, ::a),
        Def(0x3C, "Temperatura del catalizador B1S1", "°C", 2) { ab(it) / 10 - 40 },
        Def(0x42, "Voltaje del módulo", "V", 2) { ab(it) / 1000 },
        Def(0x43, "Carga absoluta", "%", 2) { ab(it) * 100 / 255 },
        Def(0x44, "Lambda comandada", "", 2) { ab(it) * 2 / 65536 },
        Def(0x45, "Acelerador relativo", "%", 1, ::pct),
        Def(0x46, "Temperatura ambiente", "°C", 1) { a(it) - 40 },
        Def(0x5C, "Temperatura del aceite", "°C", 1) { a(it) - 40 },
    )

    private val byPid = all.associateBy { it.pid }

    fun def(pid: Int): Def? = byPid[pid]

    /** Valor decodificado; null si el PID no esta en la tabla o faltan bytes. */
    fun decode(pid: Int, data: IntArray): Double? {
        val d = byPid[pid] ?: return null
        return if (data.size >= d.bytes) d.decode(data) else null
    }

    /** Estado del sistema de combustible (PID 03, byte A). */
    fun fuelSystemStatus(a: Int): String = when (a) {
        0x01 -> "Lazo abierto (motor frío)"
        0x02 -> "Lazo cerrado"
        0x04 -> "Lazo abierto por carga o corte en desaceleración"
        0x08 -> "Lazo abierto por falla del sistema"
        0x10 -> "Lazo cerrado con falla en una sonda"
        0x00 -> "Sin dato"
        else -> "Código 0x%02X".format(a)
    }
}
