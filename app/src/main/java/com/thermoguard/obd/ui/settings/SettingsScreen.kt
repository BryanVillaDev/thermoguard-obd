package com.thermoguard.obd.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.alerts.AlertNotifier
import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.ui.dashboard.DashboardViewModel
import com.thermoguard.obd.ui.dashboard.OverlayControls
import com.thermoguard.obd.ui.dashboard.SecondaryText
import com.thermoguard.obd.ui.dashboard.SectionCard
import com.thermoguard.obd.ui.dashboard.SwitchRow
import com.thermoguard.obd.ui.dashboard.WarningCard
import com.thermoguard.obd.ui.theme.NumberMedium
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgTextSecondary

/** Null si es valido; si no, el motivo. */
private fun validate(c: ThermalConfig): String? = when {
    !(c.stableFromC < c.elevatedFromC && c.elevatedFromC < c.warningFromC && c.warningFromC < c.criticalFromC) ->
        "Los umbrales deben ser estrictamente crecientes: referencia < elevada < advertencia < crítica."
    c.hysteresisC >= c.criticalFromC - c.warningFromC ->
        "La histéresis debe ser menor que la distancia entre advertencia y crítica."
    else -> null
}

@Composable
fun SettingsScreen(vm: DashboardViewModel) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ThresholdsCard(s.thermal) { c -> vm.updatePrefs { setThermal(c) } }

        SectionCard("Alertas") {
            SwitchRow("Sonido", s.soundEnabled) { v -> vm.updatePrefs { setSound(v) } }
            SwitchRow("Vibración", s.vibrationEnabled) { v -> vm.updatePrefs { setVibration(v) } }
            SwitchRow("Voz", s.ttsEnabled) { v -> vm.updatePrefs { setTts(v) } }
            Stepper("Repetir advertencias cada", s.warningCooldownSec.toDouble(), "s", 15.0, 15.0..600.0) { v ->
                vm.updatePrefs { setCooldown(v.toInt()) }
            }
            AlertTests()
        }

        SectionCard("Pantalla") {
            SwitchRow("Mantener pantalla encendida al monitorizar", s.keepScreenOn) { v -> vm.updatePrefs { setKeepScreenOn(v) } }
        }

        OverlayControls(vm, s, state.overlayPermissionMissing, showLockToggle = true)
        BatteryCard(context)

        SectionCard("Acerca de") {
            SecondaryText("ThermoGuard OBD es un monitor complementario de solo lectura: consulta datos del motor (modo 01) y códigos (modos 03 y 07). Nunca borra códigos ni actúa sobre el vehículo.")
            SecondaryText("No reemplaza el indicador del tablero ni una revisión mecánica, y no certifica que el vehículo sea seguro.")
        }
    }
}

@Composable
private fun ThresholdsCard(saved: ThermalConfig, onSave: (ThermalConfig) -> Unit) {
    // Borrador local: un valor invalido se muestra pero no se guarda.
    var draft by remember(saved) { mutableStateOf(saved) }
    val error = validate(draft)
    fun edit(c: ThermalConfig) {
        draft = c
        if (validate(c) == null) onSave(c)
    }
    SectionCard("Umbrales térmicos") {
        Text("Umbrales preventivos configurables, no son especificaciones oficiales de Mazda.", color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)
        val r = 40.0..130.0
        Stepper("Rango de referencia desde", draft.stableFromC, "°C", 1.0, r) { edit(draft.copy(stableFromC = it)) }
        Stepper("Temperatura elevada desde", draft.elevatedFromC, "°C", 1.0, r) { edit(draft.copy(elevatedFromC = it)) }
        Stepper("Advertencia desde", draft.warningFromC, "°C", 1.0, r) { edit(draft.copy(warningFromC = it)) }
        Stepper("Crítica desde", draft.criticalFromC, "°C", 1.0, r) { edit(draft.copy(criticalFromC = it)) }
        Stepper("Histéresis", draft.hysteresisC, "°C", 0.5, 0.5..5.0, decimals = 1) { edit(draft.copy(hysteresisC = it)) }
        Stepper("Subida rápida: tasa", draft.rapidRiseRateCPerMin, "°C/min", 0.5, 0.5..10.0, decimals = 1) { edit(draft.copy(rapidRiseRateCPerMin = it)) }
        Stepper("Subida rápida: desde", draft.rapidRiseMinTempC, "°C", 1.0, r) { edit(draft.copy(rapidRiseMinTempC = it)) }
        Stepper("Anomalía en ralentí desde", draft.idleAnomalyTempC, "°C", 1.0, r) { edit(draft.copy(idleAnomalyTempC = it)) }
        if (error != null) Text(error, color = TgRed, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({ draft = ThermalConfig(); onSave(ThermalConfig()) }, Modifier.fillMaxWidth()) { Text("Restaurar valores") }
    }
}

@Composable
private fun Stepper(
    label: String,
    value: Double,
    unit: String,
    step: Double,
    range: ClosedFloatingPointRange<Double>,
    decimals: Int = 0,
    onChange: (Double) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = TgTextSecondary)
            Text("%.${decimals}f %s".format(value, unit), style = NumberMedium)
        }
        OutlinedButton({ onChange((value - step).coerceIn(range)) }, Modifier.size(48.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("−") }
        OutlinedButton({ onChange((value + step).coerceIn(range)) }, Modifier.padding(start = 8.dp).size(48.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("+") }
    }
}

@Composable
private fun AlertTests() {
    val context = LocalContext.current
    val notifier = remember { AlertNotifier(context.applicationContext) }
    DisposableEffect(notifier) { onDispose { notifier.release() } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(notifier::testSound, Modifier.weight(1f)) { Text("Probar sonido", maxLines = 1) }
        OutlinedButton(notifier::testVibration, Modifier.weight(1f)) { Text("Probar vibración", maxLines = 1) }
    }
    OutlinedButton(notifier::testVoice, Modifier.fillMaxWidth()) { Text("Probar voz") }
}

@Composable
private fun BatteryCard(context: Context) {
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val ignoring = remember(refresh) {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    SectionCard("Batería y segundo plano (Samsung)") {
        SecondaryText("Para que Android no detenga la monitorización con la pantalla apagada:")
        SecondaryText("1. Ajustes > Aplicaciones > ThermoGuard OBD > Batería > Sin restricciones.")
        SecondaryText("2. Ajustes > Batería > Límites de uso en segundo plano: quita ThermoGuard de Aplicaciones en suspensión y de Aplicaciones en suspensión profunda.")
        Button({ open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }, Modifier.fillMaxWidth()) {
            Text("Abrir ajustes de la app")
        }
        if (!ignoring) {
            OutlinedButton({ open(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }, Modifier.fillMaxWidth()) {
                Text("Optimización de batería")
            }
        }
        WarningCard(
            "La monitorización no es permanente garantizada",
            "Android puede detener la app (cierre forzado, ahorro de batería del fabricante o falta de memoria). Si eso pasa, deja de haber alertas: revisa el indicador del tablero.",
        )
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}
