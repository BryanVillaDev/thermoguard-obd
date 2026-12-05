package com.thermoguard.obd.autostart

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.thermoguard.obd.R
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.service.MonitoringService

/**
 * Pegamento Android del inicio automatico. Lo llaman el receptor de ACL y el CompanionDeviceService;
 * las decisiones viven en [AutoStartPolicy].
 */
object AutoStartController {
    private const val TAG = "AutoStart"
    private const val CHANNEL = "autostart"
    private const val NOTIFICATION_ID = 3

    // En memoria: ACL y presencia de CDM llegan al mismo proceso casi a la vez.
    @Volatile private var lastStartAt = 0L

    suspend fun onTriggerConnected(context: Context, address: String?) {
        val prefs = AppPreferences(context)
        val s = prefs.currentAutoStart()
        if (!AutoStartPolicy.isTrigger(s, address)) return
        prefs.setTriggerDisconnectedAt(null)
        val now = System.currentTimeMillis()
        when (val d = AutoStartPolicy.onConnected(s, address, MonitorRepository.state.value.running, lastStartAt, now)) {
            AutoStartPolicy.OnConnect.Ignore -> Unit
            AutoStartPolicy.OnConnect.NeedsObd -> notifyOpenApp(context, "Carro detectado", "Elige el adaptador OBD en ThermoGuard para el inicio automático.")
            is AutoStartPolicy.OnConnect.Start -> {
                lastStartAt = now
                start(context, d.obdAddress, d.obdName, s.openDashboard)
            }
        }
    }

    suspend fun onTriggerDisconnected(context: Context, address: String?) {
        val prefs = AppPreferences(context)
        val s = prefs.currentAutoStart()
        if (!AutoStartPolicy.onDisconnected(s, address)) return
        prefs.setTriggerDisconnectedAt(System.currentTimeMillis())
        scheduleGraceCheck(context)
    }

    suspend fun onGraceExpired(context: Context) {
        val s = AppPreferences(context).currentAutoStart()
        val st = MonitorRepository.state.value
        if (!AutoStartPolicy.shouldStopAfterGrace(s, st.running, st.simulated, System.currentTimeMillis())) return
        // startService basta: la app tiene un servicio en primer plano, asi que no aplica el limite de segundo plano.
        try {
            context.startService(Intent(context, MonitoringService::class.java).setAction(MonitoringService.ACTION_STOP))
        } catch (e: RuntimeException) {
            Log.w(TAG, "No se pudo detener la monitorizacion", e)
        }
    }

    private fun start(context: Context, address: String, name: String?, openDashboard: Boolean) {
        // El tipo connectedDevice tambien se habilita con CHANGE_NETWORK_STATE, pero sin BLUETOOTH_CONNECT
        // el servicio no podria abrir el socket: mejor pedir al usuario que abra la app.
        if (!hasBluetoothPermission(context)) {
            notifyOpenApp(context, "Carro detectado", "Falta el permiso de Bluetooth. Toca para abrir ThermoGuard y concederlo.")
            return
        }
        try {
            MonitoringService.startReal(context, address, name)
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (Android 12+) hereda de IllegalStateException.
            Log.w(TAG, "Inicio en segundo plano rechazado", e)
            notifyTapToStart(context, address, name)
            return
        } catch (e: SecurityException) {
            Log.w(TAG, "Inicio rechazado por permisos", e)
            notifyTapToStart(context, address, name)
            return
        }
        cancelNotification(context)
        if (openDashboard) openApp(context)
    }

    /** Android no avisa si bloquea el inicio en segundo plano: en ese caso queda la notificacion del servicio. */
    private fun openApp(context: Context) {
        try {
            context.startActivity(launchIntent(context))
        } catch (e: RuntimeException) {
            Log.w(TAG, "No se pudo abrir el panel", e)
        }
    }

    private fun launchIntent(context: Context) = Intent().setClassName(context, "com.thermoguard.obd.MainActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun scheduleGraceCheck(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context, 10,
            Intent(context, GraceAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Alarma inexacta (sin permiso de alarmas exactas): "al menos 2 minutos" es lo que se necesita.
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + AutoStartPolicy.GRACE_MS, pi)
    }

    fun hasBluetoothPermission(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun hasCompanionFeature(context: Context) =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    /** true si la app esta asociada (CompanionDeviceManager) con ese dispositivo. */
    @Suppress("DEPRECATION")
    fun isAssociated(context: Context, address: String?): Boolean {
        if (address == null || !hasCompanionFeature(context)) return false
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
            } else {
                cdm.associations.any { it.equals(address, ignoreCase = true) }
            }
        } catch (e: RuntimeException) {
            false
        }
    }

    /**
     * Android 12+: pide al sistema que despierte [TriggerPresenceService] cuando el dispositivo asociado
     * se conecte o desconecte. Complementa al receptor de ACL; ambos caminos son idempotentes.
     */
    @Suppress("DEPRECATION") // La variante con ObservingDevicePresenceRequest es API 36; compileSdk es 35.
    @SuppressLint("MissingPermission")
    fun observePresence(context: Context, address: String?) {
        if (address == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !isAssociated(context, address)) return
        try {
            context.getSystemService(CompanionDeviceManager::class.java)?.startObservingDevicePresence(address)
        } catch (e: RuntimeException) {
            Log.w(TAG, "No se pudo observar la presencia", e)
        }
    }

    private fun channel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Inicio automático", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Aviso cuando se detecta el carro y la monitorización no pudo arrancar sola"
            },
        )
    }

    /** Respaldo: el toque del usuario es una excepcion valida para iniciar el servicio en primer plano. */
    private fun notifyTapToStart(context: Context, address: String, name: String?) {
        val startIntent = Intent(context, MonitoringService::class.java)
            .setAction(MonitoringService.ACTION_START_REAL)
            .putExtra(MonitoringService.EXTRA_ADDRESS, address)
            .putExtra(MonitoringService.EXTRA_NAME, name)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val startPi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(context, 11, startIntent, flags)
        } else {
            PendingIntent.getService(context, 11, startIntent, flags)
        }
        val openPi = PendingIntent.getActivity(context, 12, launchIntent(context), flags)
        post(context, "Carro detectado: toca para iniciar ThermoGuard", "Android no permitió iniciar la monitorización en segundo plano.", startPi, openPi)
    }

    private fun notifyOpenApp(context: Context, title: String, text: String) {
        val openPi = PendingIntent.getActivity(context, 12, launchIntent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        post(context, title, text, openPi, null)
    }

    @SuppressLint("MissingPermission") // Sin POST_NOTIFICATIONS el sistema la descarta; no hay otro canal.
    private fun post(context: Context, title: String, text: String, tap: PendingIntent, open: PendingIntent?) {
        channel(context)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_thermo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(tap)
        if (open != null) b.addAction(0, "Abrir ThermoGuard", open)
        try {
            context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, b.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "Sin permiso de notificaciones", e)
        }
    }

    private fun cancelNotification(context: Context) =
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
}
