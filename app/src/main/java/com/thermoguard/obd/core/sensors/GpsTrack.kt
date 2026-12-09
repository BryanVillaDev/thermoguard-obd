package com.thermoguard.obd.core.sensors

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Un fix del GPS del telefono, tal como lo entrega Android (Location). Precisiones en metros (radio al 68 %).
 * [altitudeM], [speedMps] y [verticalAccuracyM] son null si el fix no los trae.
 */
data class GpsFix(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double?,
    val accuracyM: Double,
    val speedMps: Double?,
    val verticalAccuracyM: Double?,
)

/** Un valor derivado con el timestamp del fix del que salio. */
data class TimedValue(val value: Double, val timeMs: Long)

/**
 * Distancia, velocidad, altitud y pendiente a partir de los fixes del GPS. Un fix se descarta si su precision
 * es peor que [maxAccuracyM], si llega fuera de orden o si implica moverse a mas de [maxSpeedMps] desde el
 * ultimo punto sumado (salto imposible). En parado (velocidad < [stillSpeedMps]) el desplazamiento menor que
 * la precision del fix es deriva: no suma y el punto de referencia no se mueve, asi la deriva no se acumula.
 *
 * La altitud solo cuenta con precision vertical conocida y no peor que [maxVerticalAccuracyM]. Altitud y
 * pendiente salen de una recta ajustada a la altitud contra la distancia de los ultimos [gradeWindowM] metros
 * recorridos (la altitud es la recta evaluada en el punto actual). Un fix con altitud mala corta la serie: la pendiente vuelve a null hasta juntar otra ventana.
 */
class GpsTrack(
    private val maxAccuracyM: Double = 25.0,
    private val maxSpeedMps: Double = 70.0,
    private val stillSpeedMps: Double = 0.5,
    private val gradeWindowM: Double = 50.0,
    private val maxVerticalAccuracyM: Double = 15.0,
) {
    /** Metros acumulados del viaje. */
    var distanceM = 0.0
        private set
    val distanceKm: Double get() = distanceM / 1000.0

    /** Km/h del ultimo fix aceptado: la del GPS, o la implicita entre puntos si el fix no la trae. */
    var speedKmh: TimedValue? = null
        private set

    /** Altitud suavizada (m). */
    var altitudeM: TimedValue? = null
        private set

    /** Pendiente (%) sobre [gradeWindowM]; positiva en subida. */
    var gradePct: TimedValue? = null
        private set

    /** Ultimo punto que sumo distancia (o el primero): la deriva y los saltos se miden contra el. */
    private var anchor: GpsFix? = null
    private var lastTimeMs: Long? = null

    /** (metros recorridos, altitud) de los fixes con altitud buena, del mas viejo al mas nuevo. */
    private val altitudes = ArrayDeque<Pair<Double, Double>>()

    /** Devuelve si el fix se acepto. */
    fun onFix(fix: GpsFix): Boolean {
        if (!(fix.accuracyM <= maxAccuracyM) || fix.lat.isNaN() || fix.lon.isNaN()) return false
        if (lastTimeMs?.let { fix.timeMs <= it } == true) return false
        val a = anchor
        if (a == null) {
            anchor = fix
            speedKmh = fix.speedMps?.let { TimedValue(it * 3.6, fix.timeMs) }
        } else {
            val d = haversineM(a.lat, a.lon, fix.lat, fix.lon)
            val implicitMps = d / ((fix.timeMs - a.timeMs) / 1000.0)
            if (implicitMps > maxSpeedMps) return false
            val v = fix.speedMps ?: implicitMps
            if (v >= stillSpeedMps || d >= fix.accuracyM) {
                distanceM += d
                anchor = fix
            }
            speedKmh = TimedValue(v * 3.6, fix.timeMs)
        }
        lastTimeMs = fix.timeMs
        onAltitude(fix)
        return true
    }

    private fun onAltitude(fix: GpsFix) {
        val alt = fix.altitudeM
        val va = fix.verticalAccuracyM
        if (alt == null || va == null || !(va <= maxVerticalAccuracyM)) {
            altitudes.clear()
            altitudeM = null
            gradePct = null
            return
        }
        // En parado se promedia sobre el ultimo punto: la cola no crece sin distancia recorrida.
        val last = altitudes.lastOrNull()
        if (last?.first == distanceM) altitudes[altitudes.size - 1] = distanceM to last.second + PARKED_SMOOTHING * (alt - last.second)
        else altitudes.addLast(distanceM to alt)
        // Se conserva un solo punto a la ventana o mas atras: el mas cercano a [gradeWindowM].
        while (altitudes.size > 1 && distanceM - altitudes[1].first >= gradeWindowM) altitudes.removeFirst()

        // Recta por minimos cuadrados (altitud contra distancia): suaviza el ruido y no se atrasa en una rampa.
        val n = altitudes.size
        val meanD = altitudes.sumOf { it.first } / n
        val meanA = altitudes.sumOf { it.second } / n
        val sdd = altitudes.sumOf { (it.first - meanD) * (it.first - meanD) }
        val slope = if (sdd > 0) altitudes.sumOf { (it.first - meanD) * (it.second - meanA) } / sdd else 0.0
        altitudeM = TimedValue(meanA + slope * (distanceM - meanD), fix.timeMs)
        val run = distanceM - altitudes.first().first
        gradePct = if (run >= gradeWindowM) TimedValue(slope * 100.0, fix.timeMs) else null
    }

    companion object {
        /** Peso de cada fix nuevo sobre la altitud mientras no hay distancia recorrida. */
        private const val PARKED_SMOOTHING = 0.25

        /** Radio medio de la Tierra (IUGG). */
        const val EARTH_RADIUS_M = 6_371_008.8

        fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val h = sin(dLat / 2).let { it * it } +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
            return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceAtMost(1.0)))
        }
    }
}
