package com.thermoguard.obd.ui.connection

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.core.bluetooth.BluetoothObdTransport
import com.thermoguard.obd.data.repository.ConnectionPhase
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.rememberNotificationGate
import com.thermoguard.obd.simulation.SimScenario
import com.thermoguard.obd.ui.dashboard.DashboardViewModel
import com.thermoguard.obd.ui.dashboard.SecondaryText
import com.thermoguard.obd.ui.dashboard.SectionCard
import com.thermoguard.obd.ui.dashboard.StatusChip
import com.thermoguard.obd.ui.dashboard.WarningCard
import com.thermoguard.obd.ui.dashboard.connectionStatus
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgOutline
import com.thermoguard.obd.ui.theme.TgSurfaceHigh
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextSecondary

private val OBD_NAME = Regex("OBD|ELM|V-?LINK|VGATE", RegexOption.IGNORE_CASE)

private data class Paired(val address: String, val name: String?)

private fun hasBtPermission(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
private fun btEnabled(a: BluetoothAdapter?) = runCatching { a?.isEnabled == true }.getOrDefault(false)

@SuppressLint("MissingPermission")
private fun BluetoothDevice.toPaired() = Paired(address, try { name } catch (_: SecurityException) { null })

/**
 * Conexion real o simulador. Toda monitorizacion arranca aqui, con un toque explicito y la
 * Activity visible. Nunca se cae al simulador si la conexion real falla.
 */
@Composable
fun ConnectionScreen(vm: DashboardViewModel, onStarted: () -> Unit) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val gate = rememberNotificationGate()

    // Se reevalua permiso, adaptador y emparejados al volver de Ajustes o de un dialogo del sistema.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }

    val btPerm = remember(refresh) { hasBtPermission(context) }
    val adapter = remember { context.getSystemService(BluetoothManager::class.java)?.adapter }
    val btOn = remember(refresh) { btEnabled(adapter) }
    val devices = remember(refresh, btPerm, btOn) {
        if (btPerm && btOn) BluetoothObdTransport.bondedDevices(context).map { it.toPaired() } else emptyList()
    }.sortedWith(compareByDescending<Paired> { it.address == settings.lastDeviceAddress }.thenByDescending { OBD_NAME.containsMatchIn(it.name.orEmpty()) })

    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = devices.firstOrNull { it.address == (selected ?: settings.lastDeviceAddress) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StatusCard(state, onStop = vm::stop)

        SectionCard("Adaptador ELM327 por Bluetooth") {
            when {
                adapter == null -> SecondaryText("Este teléfono no tiene Bluetooth.")
                !btPerm -> WarningCard(
                    "Permiso de Bluetooth",
                    "ThermoGuard necesita el permiso de dispositivos cercanos para conectarse al adaptador ELM327 que ya emparejaste. No busca ni escanea otros dispositivos.",
                    color = TgBlue,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Permitir") }
                        OutlinedButton({ openAppDetails(context) }) { Text("Ajustes de la app") }
                    }
                }
                !btOn -> WarningCard("Bluetooth apagado", "Activa el Bluetooth para ver el adaptador emparejado.") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({
                            runCatching { enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                                .onFailure { open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                        }) { Text("Activar Bluetooth") }
                        OutlinedButton({ open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Ajustes") }
                    }
                }
                devices.isEmpty() -> SecondaryText("No hay dispositivos emparejados. Sigue las instrucciones de abajo para vincular el ELM327.")
                else -> {
                    SecondaryText("Dispositivos emparejados")
                    devices.forEach { d ->
                        DeviceRow(d, selected = d == chosen, lastUsed = d.address == settings.lastDeviceAddress) { selected = d.address }
                    }
                }
            }
            Button(
                onClick = { chosen?.let { d -> gate { vm.connectReal(d.address, d.name); onStarted() } } },
                enabled = chosen != null && btPerm && btOn,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(chosen?.let { "Conectar a ${it.name ?: it.address}" } ?: "Elige un dispositivo", style = MaterialTheme.typography.titleMedium) }
        }

        PairingHelp()
        SimulatorSection(settings.simTimeScale, onScale = { s -> vm.updatePrefs { setSimTimeScale(s) } }) { scenario ->
            gate { vm.startSimulation(scenario); onStarted() }
        }
    }
}

@Composable
private fun StatusCard(state: MonitorState, onStop: () -> Unit) {
    SectionCard("Estado") {
        val (text, color) = connectionStatus(state)
        StatusChip(text, color)
        if (state.running) {
            Text(
                (if (state.simulated) "Simulador: ${state.scenario?.label.orEmpty()}" else state.deviceName ?: state.deviceAddress.orEmpty()),
                style = MaterialTheme.typography.titleMedium,
            )
            SecondaryText(state.phase.label + if (state.phaseDetail.isNotBlank()) ": ${state.phaseDetail}" else "")
            if (state.phase == ConnectionPhase.RECONNECTING) SecondaryText("Intento de reconexión ${state.reconnectAttempt}")
            OutlinedButton(onStop, Modifier.fillMaxWidth()) { Text("Desconectar y detener") }
        } else {
            SecondaryText("Sin monitorización. Elige el adaptador o un escenario del simulador.")
        }
    }
}

@Composable
private fun DeviceRow(d: Paired, selected: Boolean, lastUsed: Boolean, onClick: () -> Unit) {
    val obd = OBD_NAME.containsMatchIn(d.name.orEmpty())
    Surface(
        color = if (selected) TgTeal.copy(alpha = 0.12f) else TgSurfaceHigh,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (selected) TgTeal else TgOutline),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(d.name ?: "Sin nombre", style = MaterialTheme.typography.titleMedium, color = if (obd) TgText else TgTextSecondary, fontWeight = if (obd) FontWeight.SemiBold else null)
            Text(d.address, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = TgTextSecondary)
            val tags = listOfNotNull("Último usado".takeIf { lastUsed }, "Posible adaptador OBD".takeIf { obd })
            if (tags.isNotEmpty()) Text(tags.joinToString("  ·  "), style = MaterialTheme.typography.labelSmall, color = TgTeal)
        }
    }
}

@Composable
private fun PairingHelp() {
    SectionCard("Cómo vincular el ELM327") {
        listOf(
            "1. Conecta el adaptador al puerto OBD-II (bajo el tablero, lado del conductor).",
            "2. Pon el contacto del vehículo en ON (o el motor encendido).",
            "3. En Ajustes de Android > Bluetooth, vincula el adaptador (suele llamarse OBDII, ELM327, V-LINK o Vgate).",
            "4. Si pide PIN, el usual es 1234 o 0000.",
            "5. Vuelve aquí, elige el adaptador y toca Conectar.",
        ).forEach { SecondaryText(it) }
    }
}

private val SCALES = listOf(1, 5, 10, 30)

@Composable
private fun SimulatorSection(scale: Int, onScale: (Int) -> Unit, onStart: (SimScenario) -> Unit) {
    var scenario by rememberSaveable { mutableStateOf(SimScenario.NORMAL_WARMUP) }
    Surface(color = TgOrange.copy(alpha = 0.08f), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, TgOrange.copy(alpha = 0.6f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("MODO SIMULADOR (DATOS FICTICIOS)", style = LabelCaps, color = TgOrange)
            SecondaryText("Sirve para probar alertas y pantallas sin el vehículo. Ningún dato del simulador proviene del motor.")
            Text("Velocidad del tiempo", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SCALES.forEach { s -> Segment("${s}x", s == scale, Modifier.weight(1f)) { onScale(s) } }
            }
            SimScenario.entries.forEach { s ->
                Surface(
                    color = if (s == scenario) TgOrange.copy(alpha = 0.16f) else TgSurfaceHigh,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (s == scenario) TgOrange else TgOutline),
                    modifier = Modifier.fillMaxWidth().clickable { scenario = s },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(s.label, style = MaterialTheme.typography.titleSmall)
                        Text(s.description, style = MaterialTheme.typography.bodySmall, color = TgTextSecondary)
                    }
                }
            }
            OutlinedButton({ onStart(scenario) }, Modifier.fillMaxWidth().height(56.dp)) {
                Text("Iniciar simulación: ${scenario.label}", color = TgOrange)
            }
        }
    }
}

@Composable
private fun Segment(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        color = if (selected) TgOrange else TgSurfaceHigh,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.height(40.dp).clickable(onClick = onClick),
    ) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = if (selected) MaterialTheme.colorScheme.background else TgText, style = MaterialTheme.typography.labelLarge)
        }
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}

private fun openAppDetails(context: Context) =
    open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
