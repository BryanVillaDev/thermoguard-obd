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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import com.thermoguard.obd.ui.components.RowDivider
import com.thermoguard.obd.ui.components.ScreenTitle
import com.thermoguard.obd.ui.components.Segmented
import com.thermoguard.obd.ui.components.SimTag
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgCrimsonBright
import com.thermoguard.obd.ui.theme.TgHairline
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.TgSilver
import com.thermoguard.obd.ui.theme.glass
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
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        ScreenTitle("Conexión", "Adaptador OBD-II y simulador")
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
                    devices.forEachIndexed { i, d ->
                        if (i > 0) RowDivider()
                        DeviceRow(d, selected = d == chosen, lastUsed = d.address == settings.lastDeviceAddress) { selected = d.address }
                    }
                }
            }
            Button(
                onClick = { chosen?.let { d -> gate { vm.connectReal(d.address, d.name); onStarted() } } },
                enabled = chosen != null && btPerm && btOn,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(chosen?.let { "Conectar a ${it.name ?: it.address}" } ?: "Elige un dispositivo", style = MaterialTheme.typography.titleMedium, maxLines = 1) }
        }

        PairingHelp()
        AutoStartCard()
        SimulatorSection(settings.simTimeScale, onScale = { s -> vm.updatePrefs { setSimTimeScale(s) } }) { scenario ->
            gate { vm.startSimulation(scenario); onStarted() }
        }
    }
}

@Composable
private fun StatusCard(state: MonitorState, onStop: () -> Unit) {
    SectionCard("Estado") {
        val (text, color) = connectionStatus(state)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusChip(text, color)
            if (state.simulated) SimTag()
        }
        if (state.running) {
            Text(
                (if (state.simulated) "Simulador: ${state.scenario?.label.orEmpty()}" else state.deviceName ?: state.deviceAddress.orEmpty()),
                style = MaterialTheme.typography.titleLarge, color = TgText,
            )
            SecondaryText(state.phase.label + if (state.phaseDetail.isNotBlank()) ": ${state.phaseDetail}" else "")
            if (state.phase == ConnectionPhase.RECONNECTING) SecondaryText("Intento de reconexión ${state.reconnectAttempt}")
            OutlinedButton(onStop, Modifier.fillMaxWidth().height(52.dp), border = BorderStroke(1.dp, TgHairline)) {
                LineIcon(TgIcon.STOP, color = TgText, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("Desconectar y detener", color = TgText)
            }
        } else {
            state.autoStopReason?.let { SecondaryText("Se detuvo solo: $it. El viaje quedó en Historial.") }
            SecondaryText("Sin monitorización. Elige el adaptador o un escenario del simulador.")
        }
    }
}

@Composable
private fun DeviceRow(d: Paired, selected: Boolean, lastUsed: Boolean, onClick: () -> Unit) {
    val obd = OBD_NAME.containsMatchIn(d.name.orEmpty())
    val bg by animateColorAsState(if (selected) TgSurfaceHigh else Color.Transparent, tween(220), label = "devBg")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(bg)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Linea carmesi de seleccion, como en las listas del sistema de cabina.
        Box(Modifier.width(3.dp).height(36.dp).background(if (selected) TgCrimsonBright else Color.Transparent, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(40.dp).background(TgSurfaceHigh, CircleShape), contentAlignment = Alignment.Center) {
            LineIcon(TgIcon.SIGNAL, color = if (obd) TgSilver else TgTextSecondary, size = 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name ?: "Sin nombre", style = MaterialTheme.typography.titleMedium, color = if (obd) TgText else TgTextSecondary, fontWeight = if (obd) FontWeight.SemiBold else null)
            Text(d.address, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = TgTextSecondary)
            val tags = listOfNotNull("Último usado".takeIf { lastUsed }, "Posible adaptador OBD".takeIf { obd })
            if (tags.isNotEmpty()) Text(tags.joinToString("  ·  ").uppercase(), style = LabelCaps, color = TgTeal)
        }
        if (selected) LineIcon(TgIcon.CHECK, color = TgText, size = 22.dp)
    }
}

@Composable
private fun PairingHelp() {
    SectionCard("Cómo vincular el ELM327") {
        listOf(
            "Conecta el adaptador al puerto OBD-II (bajo el tablero, lado del conductor).",
            "Pon el contacto del vehículo en ON (o el motor encendido).",
            "En Ajustes de Android > Bluetooth, vincula el adaptador (suele llamarse OBDII, ELM327, V-LINK o Vgate).",
            "Si pide PIN, el usual es 1234 o 0000.",
            "Vuelve aquí, elige el adaptador y toca Conectar.",
        ).forEachIndexed { i, text ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(26.dp).border(1.dp, TgHairline, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = TgSilver)
                }
                Spacer(Modifier.width(12.dp))
                Text(text, color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

private val SCALES = listOf(1, 5, 10, 30)

@Composable
private fun SimulatorSection(scale: Int, onScale: (Int) -> Unit, onStart: (SimScenario) -> Unit) {
    var scenario by rememberSaveable { mutableStateOf(SimScenario.NORMAL_WARMUP) }
    val shape = RoundedCornerShape(24.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("MODO SIMULADOR (DATOS FICTICIOS)", style = LabelCaps, color = TgOrange, modifier = Modifier.weight(1f))
            SimTag()
        }
        Column(
            Modifier.fillMaxWidth().glass(shape, tint = TgOrange.copy(alpha = 0.06f)).border(1.dp, TgOrange.copy(alpha = 0.5f), shape).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SecondaryText("Sirve para probar alertas y pantallas sin el vehículo. Ningún dato del simulador proviene del motor.")
            Text("Velocidad del tiempo", style = MaterialTheme.typography.titleSmall, color = TgText)
            Segmented(SCALES.map { "${it}x" }, SCALES.indexOf(scale), { onScale(SCALES[it]) }, accent = TgOrange)
            SimScenario.entries.forEachIndexed { i, s ->
                if (i > 0) RowDivider()
                val on = s == scenario
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
                        .selectable(on, role = Role.RadioButton) { scenario = s }.padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(22.dp).border(1.5.dp, if (on) TgOrange else TgHairline, CircleShape), contentAlignment = Alignment.Center) {
                        if (on) Box(Modifier.size(11.dp).background(TgOrange, CircleShape))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.label, style = MaterialTheme.typography.titleSmall, color = if (on) TgText else TgSilver)
                        Text(s.description, style = MaterialTheme.typography.bodySmall, color = TgTextSecondary)
                    }
                }
            }
            Button(
                { onStart(scenario) }, Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TgOrange, contentColor = TgBackground),
            ) {
                LineIcon(TgIcon.PLAY, color = TgBackground, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("Iniciar simulación: ${scenario.label}", fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}

private fun openAppDetails(context: Context) =
    open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
