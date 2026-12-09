package com.thermoguard.obd.alerts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.thermoguard.obd.R
import com.thermoguard.obd.core.alerts.AlertDecision
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.alerts.AlertMessages
import com.thermoguard.obd.core.alerts.AlertReason
import com.thermoguard.obd.core.electrical.ElectricalEvent
import com.thermoguard.obd.core.electrical.ElectricalSeverity
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.service.MonitoringService
import java.util.Locale
import kotlin.math.roundToInt

object Notifications {
    const val ONGOING_ID = 1
    const val ALERT_ID = 2
    const val AUTO_STOP_ID = 4
    const val ELECTRICAL_ID = 5
    const val GUIDED_ID = 6

    const val CH_MONITORING = "monitoring"
    const val CH_WARNING = "warning"
    const val CH_CRITICAL = "critical"

    const val COLOR_TEAL = 0xFF32D9AB.toInt()
    const val COLOR_BLUE = 0xFF60A5FA.toInt()
    const val COLOR_YELLOW = 0xFFFACC15.toInt()
    const val COLOR_ORANGE = 0xFFFB923C.toInt()
    const val COLOR_RED = 0xFFEF4444.toInt()
    const val COLOR_GREY = 0xFF98A2B3.toInt()

    private const val SIM_PREFIX = "[SIMULADOR] "

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val monitoring = NotificationChannel(CH_MONITORING, "Monitorización activa", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Temperatura actual mientras ThermoGuard está monitorizando"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        // AlertNotifier reproduce el audio y la vibracion: los canales van sin sonido propio.
        val warning = NotificationChannel(CH_WARNING, "Advertencias de temperatura", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Temperatura elevada, subida rápida, anomalía en ralentí o posible fallo del electroventilador"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val critical = NotificationChannel(CH_CRITICAL, "Alarmas críticas", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Temperatura crítica o monitorización perdida"
            setSound(null, null)
            enableVibration(false)
            setBypassDnd(true) // el sistema solo lo respeta si el usuario lo permite
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannels(listOf(monitoring, warning, critical))
    }

    fun ongoing(context: Context, state: MonitorState): Notification {
        val open = openAppIntent(context)
        val stop = PendingIntent.getService(
            context, 1,
            Intent(context, MonitoringService::class.java).setAction(MonitoringService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val sim = if (state.simulated) SIM_PREFIX else ""
        val trend = trendText(state)
        val title = sim + "Refrigerante: " + tempText(state) + (trend?.let { "  $it" } ?: "")
        val text = stateLabel(state) + ", " + state.phase.label + (if (state.extendedRecording) ", grabación extendida" else "")
        return NotificationCompat.Builder(context, CH_MONITORING)
            .setSmallIcon(R.drawable.ic_stat_thermo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + (state.phaseDetail.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: "")))
            .setColor(severityColor(state))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Abrir panel", open)
            .apply {
                if (state.arrivalOffer) addAction(0, "Seguir grabando 5 min", PendingIntent.getService(
                    context, 3, Intent(context, MonitoringService::class.java).setAction(MonitoringService.ACTION_KEEP_RECORDING),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ))
            }
            .addAction(0, "Detener", stop)
            .build()
    }

    /** Aviso silencioso de que el monitoreo se detuvo solo; el viaje queda guardado en Historial. */
    fun autoStopped(context: Context, reason: String): Notification =
        NotificationCompat.Builder(context, CH_MONITORING)
            .setSmallIcon(R.drawable.ic_stat_thermo)
            .setContentTitle("Monitoreo detenido")
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$reason. El viaje quedó guardado en Historial."))
            .setColor(COLOR_GREY)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()

    /** Aborto de la prueba guiada: rojo, por encima de todo, con la instruccion. */
    fun guidedAbort(context: Context, reason: String, instruction: String): Notification =
        NotificationCompat.Builder(context, CH_CRITICAL)
            .setSmallIcon(R.drawable.ic_stat_thermo)
            .setContentTitle("Prueba abortada: $reason")
            .setContentText(instruction)
            .setStyle(NotificationCompat.BigTextStyle().bigText(instruction))
            .setColor(COLOR_RED)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .build()

    fun contentKey(state: MonitorState): String {
        val t = state.thermal
        val trend = t.trendCPerMin?.let { String.format(Locale.US, "%.1f", it) }
        return listOf(
            state.running, state.simulated, state.arrivalOffer, state.extendedRecording, t.currentC?.roundToInt(), t.isStale, trend,
            state.phase, state.phaseDetail, t.state, state.alert.level,
        ).joinToString("|")
    }

    /** Notificacion de alerta (advertencia, critica o monitorizacion perdida). */
    fun alert(context: Context, d: AlertDecision, simulated: Boolean, reAlert: Boolean): Notification {
        val critical = d.level == AlertLevel.CRITICAL
        val lost = d.level == AlertLevel.MONITORING_LOST
        val title = (if (simulated) SIM_PREFIX else "") + when {
            critical -> "TEMPERATURA CRÍTICA"
            lost -> "Monitorización perdida"
            d.reason == AlertReason.IDLE_ANOMALY -> "Anomalía térmica en ralentí"
            d.reason == AlertReason.RAPID_RISE -> "Subida rápida de temperatura"
            else -> "Temperatura elevada"
        }
        val message = d.message.ifBlank { AlertMessages.forReason(d.reason) }
        val b = NotificationCompat.Builder(context, if (critical || lost) CH_CRITICAL else CH_WARNING)
            .setSmallIcon(R.drawable.ic_stat_thermo)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setColor(if (critical || lost) COLOR_RED else COLOR_ORANGE)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(if (critical || lost) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context))
            .setOngoing(critical || lost)
            .setAutoCancel(!(critical || lost))
            .setOnlyAlertOnce(!reAlert)
        if (d.acknowledged) b.setSubText("Alarma reconocida, sonido en pausa")
        if ((critical || lost) && !d.acknowledged) {
            val ack = PendingIntent.getService(
                context, 2,
                Intent(context, MonitoringService::class.java).setAction(MonitoringService.ACTION_ACK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            b.addAction(0, "Reconocer alarma", ack)
        }
        return b.build()
    }

    /**
     * Alerta electrica: muestra el mismo evento inmutable que queda en el historial (con su numero).
     * Los avisos preventivos solo actualizan la notificacion; advertencia y critica vuelven a avisar.
     */
    fun electrical(context: Context, e: ElectricalEvent, simulated: Boolean): Notification {
        val critical = e.severity == ElectricalSeverity.CRITICAL
        val title = (if (simulated) SIM_PREFIX else "") + e.type.label + " · evento eléctrico #${e.id}"
        val text = "${e.category.label}. ${e.message}"
        return NotificationCompat.Builder(context, if (critical) CH_CRITICAL else CH_WARNING)
            .setSmallIcon(R.drawable.ic_stat_thermo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setColor(if (critical) COLOR_RED else if (e.severity == ElectricalSeverity.WARNING) COLOR_ORANGE else COLOR_YELLOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .setOnlyAlertOnce(e.severity < ElectricalSeverity.WARNING)
            .build()
    }

    fun stateLabel(s: ThermalState): String = when (s) {
        ThermalState.WARMING_UP -> "Calentando"
        ThermalState.STABLE -> "Estable"
        ThermalState.ELEVATED -> "Elevada"
        ThermalState.WARNING -> "Advertencia"
        ThermalState.CRITICAL -> "CRÍTICA"
        ThermalState.SENSOR_UNAVAILABLE -> "Sin dato del sensor"
        ThermalState.CONNECTION_LOST -> "Conexión perdida"
    }

    fun stateLabel(state: MonitorState): String =
        if (state.thermal.isStale && state.thermal.state.isTemperatureLevel) "Dato desactualizado" else stateLabel(state.thermal.state)

    /** Sin dato fresco nunca hay color de "estable": gris, salvo alarma critica o perdida activa. */
    fun severityColor(state: MonitorState): Int {
        val t = state.thermal
        val level = state.alert.level
        return when {
            level == AlertLevel.CRITICAL || level == AlertLevel.MONITORING_LOST -> COLOR_RED
            t.isStale || t.currentC == null || !t.state.isTemperatureLevel -> COLOR_GREY
            t.state == ThermalState.CRITICAL -> COLOR_RED
            t.state == ThermalState.WARNING || level == AlertLevel.WARNING -> COLOR_ORANGE
            t.state == ThermalState.ELEVATED -> COLOR_YELLOW
            t.state == ThermalState.WARMING_UP -> COLOR_BLUE
            else -> COLOR_TEAL
        }
    }

    /** -1 baja, 0 estable, 1 sube; null si no hay tendencia fiable. */
    fun trendDirection(state: MonitorState): Int? {
        val t = state.thermal
        val v = t.trendCPerMin ?: return null
        if (t.isStale) return null
        return when {
            v > 0.5 -> 1
            v < -0.5 -> -1
            else -> 0
        }
    }

    private fun tempText(state: MonitorState): String {
        val t = state.thermal
        val c = t.currentC ?: return "-- °C"
        return if (t.isStale) "-- °C (dato desactualizado, último ${c.roundToInt()} °C)" else "${c.roundToInt()} °C"
    }

    private fun trendText(state: MonitorState): String? {
        val dir = trendDirection(state) ?: return null
        val v = state.thermal.trendCPerMin ?: return null
        val arrow = when (dir) { 1 -> "↑"; -1 -> "↓"; else -> "→" }
        return arrow + " " + String.format(Locale.US, "%+.1f °C/min", v)
    }

    private fun openAppIntent(context: Context): PendingIntent {
        // Por nombre de clase: evita acoplar este archivo a MainActivity.
        val i = Intent().setClassName(context, "com.thermoguard.obd.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
