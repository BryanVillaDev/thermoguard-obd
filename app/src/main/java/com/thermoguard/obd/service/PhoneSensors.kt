package com.thermoguard.obd.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.thermoguard.obd.core.sensors.GpsFix
import com.thermoguard.obd.core.sensors.GpsTrack
import com.thermoguard.obd.core.sensors.PitchCalibration
import com.thermoguard.obd.core.sensors.PitchEstimator
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.data.repository.PhoneSensorsInfo

/**
 * GPS (velocidad, altitud, pendiente y distancia) y acelerometro (inclinacion longitudinal) del telefono durante
 * el monitoreo. Sin permiso de ubicacion, el GPS queda vacio y el resto sigue igual.
 */
class PhoneSensors(private val ctx: Context, private val onCalibration: (String) -> Unit) {
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private var track = GpsTrack()
    val pitch = PitchEstimator()
    /** Velocidad OBD reciente, para enseñarle al estimador el eje de avance (acelera en recta). */
    @Volatile var obdSpeed: Pair<Long, Double>? = null
    private var prevSpeed: Pair<Long, Double>? = null
    private var lastPublish = 0L

    private val location = LocationListener { l -> onLocation(l) }
    private val accel = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val now = System.currentTimeMillis()
            val s = obdSpeed
            val p = prevSpeed
            // En recta y acelerando: velocidad OBD subiendo al menos 1 m/s2 entre lecturas recientes.
            val straight = s != null && p != null && s.first > p.first && now - s.first < 2_000 &&
                (s.second - p.second) / 3.6 / ((s.first - p.first) / 1000.0) >= 1.0
            if (s != null && s != p) prevSpeed = s
            pitch.onAccel(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble(), now, straight)
            if (now - lastPublish >= 500) { lastPublish = now; publish() }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun granted() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(savedCalibration: String?) {
        track = GpsTrack()
        savedCalibration?.let(PitchCalibration::decode)?.let(pitch::restore)
        ensureGps()
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(accel, it, SensorManager.SENSOR_DELAY_GAME) }
        publish()
    }

    private var gpsOn = false

    /** Abre el GPS si hay permiso y aun no estaba abierto (el permiso puede llegar con la sesion en curso). */
    @SuppressLint("MissingPermission")
    fun ensureGps() {
        if (gpsOn || !granted()) return
        gpsOn = runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, location, Looper.getMainLooper()) }.isSuccess
        publish()
    }

    fun stop() {
        gpsOn = false
        runCatching { lm.removeUpdates(location) }
        runCatching { sm.unregisterListener(accel) }
    }

    /** El usuario indica que el carro esta en plano. */
    fun calibrateLevel(): Boolean = pitch.calibrateLevel().also { ok ->
        if (ok) pitch.calibration?.encode()?.let(onCalibration)
        publish()
    }

    private fun onLocation(l: Location) {
        val vAcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && l.hasVerticalAccuracy()) l.verticalAccuracyMeters.toDouble() else null
        track.onFix(GpsFix(
            timeMs = l.time, lat = l.latitude, lon = l.longitude,
            altitudeM = if (l.hasAltitude()) l.altitude else null,
            accuracyM = if (l.hasAccuracy()) l.accuracy.toDouble() else Double.MAX_VALUE,
            speedMps = if (l.hasSpeed()) l.speed.toDouble() else null,
            verticalAccuracyM = vAcc,
        ))
        publish()
    }

    private fun publish() {
        val p = pitch.pitch()
        MonitorRepository.update {
            it.copy(sensors = PhoneSensorsInfo(
                gpsSpeedKmh = track.speedKmh?.value, altitudeM = track.altitudeM?.value, slopePct = track.gradePct?.value,
                gpsDistanceKm = track.distanceKm.takeIf { track.speedKmh != null || it > 0 },
                gpsAt = track.speedKmh?.timeMs,
                pitchDeg = p?.degrees, pitchSigned = p?.signed == true, pitchAt = p?.timeMs,
                pitchCalibrated = pitch.calibration != null, gpsPermission = granted(),
            ))
        }
    }
}
