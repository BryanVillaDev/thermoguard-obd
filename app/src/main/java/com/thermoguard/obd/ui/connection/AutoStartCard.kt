package com.thermoguard.obd.ui.connection

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.IntentSender
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.thermoguard.obd.autostart.AutoStartController
import com.thermoguard.obd.autostart.AutoStartPolicy
import com.thermoguard.obd.core.bluetooth.BluetoothObdTransport
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.preferences.AutoStartSettings
import kotlinx.coroutines.launch

// Colores propios: no depende de ui/theme, que se esta rediseñando.
private val Bg = Color(0xFF121418)
private val Fg = Color(0xFFF8FAFC)
private val Muted = Color(0xFF8A9099)
private val Accent = Color(0xFFB3122E)

private data class Bonded(val address: String, val name: String?, val majorClass: Int?)

@SuppressLint("MissingPermission") // Solo se llama con BLUETOOTH_CONNECT concedido.
private fun BluetoothDevice.toBonded() = Bonded(
    address,
    try { name } catch (_: SecurityException) { null },
    try { bluetoothClass?.majorDeviceClass } catch (_: SecurityException) { null },
)

/**
 * Inicio automatico: cuando el Bluetooth del carro (receptor de audio o manos libres) se conecta al
 * telefono, arranca la monitorizacion del ELM327 guardado y abre el panel.
 */
@Composable
fun AutoStartCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { AppPreferences(context) }
    val scope = rememberCoroutineScope()
    val s by prefs.autoStart.collectAsState(initial = AutoStartSettings())

    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val associateLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        refresh++
        if (r.resultCode == Activity.RESULT_OK) {
            AutoStartController.observePresence(context, s.triggerAddress)
            message = "Asociado. Android permitirá iniciar ThermoGuard en segundo plano."
        } else {
            message = "No se completó la asociación."
        }
    }

    val btPerm = remember(refresh) { AutoStartController.hasBluetoothPermission(context) }
    val devices = remember(refresh, btPerm) {
        if (btPerm) BluetoothObdTransport.bondedDevices(context).map { it.toBonded() } else emptyList()
    }.sortedByDescending { AutoStartPolicy.looksLikeCar(it.name, it.majorClass) }
    val associated = remember(refresh, s.triggerAddress) { AutoStartController.isAssociated(context, s.triggerAddress) }
    val cdmAvailable = remember { AutoStartController.hasCompanionFeature(context) }
    // Idempotente: reafirma la observacion de presencia (Android 12+) si ya hay asociacion.
    LaunchedEffect(associated, s.enabled, s.triggerAddress) {
        if (associated && s.enabled) AutoStartController.observePresence(context, s.triggerAddress)
    }

    Column(
        modifier.fillMaxWidth().background(Bg, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Inicio automático", color = Fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Info(
            "Cuando el Bluetooth del carro se conecta al teléfono (receptor de audio del encendedor, radio o manos libres), " +
                "ThermoGuard empieza a monitorizar el adaptador OBD guardado sin que toques el teléfono.",
        )
        ToggleRow("Activar inicio automático", s.enabled) { v -> scope.launch { prefs.setAutoStartEnabled(v) } }

        Text("Adaptador OBD: " + (s.obdName ?: s.obdAddress ?: "ninguno, conéctalo una vez desde esta pantalla"), color = Fg, fontSize = 14.sp)

        Text("Dispositivo que enciende con el carro", color = Fg, fontWeight = FontWeight.Medium)
        when {
            !btPerm -> {
                Info("Hace falta el permiso de dispositivos cercanos para ver los dispositivos emparejados.")
                AccentButton("Permitir Bluetooth") {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }
            }
            devices.isEmpty() -> Info("No hay dispositivos emparejados. Empareja primero el receptor del carro en Ajustes de Bluetooth.")
            else -> devices.forEach { d ->
                val selected = d.address.equals(s.triggerAddress, ignoreCase = true)
                val note = when {
                    AutoStartPolicy.looksLikeObd(d.name) -> "Adaptador OBD: solo sirve si se conecta solo al teléfono, y el ELM327 normalmente no lo hace"
                    AutoStartPolicy.looksLikeCar(d.name, d.majorClass) -> "Sugerido: parece audio del carro"
                    else -> null
                }
                Row(
                    Modifier.fillMaxWidth().clickable {
                        scope.launch { prefs.setAutoStartTrigger(d.address, d.name) }
                        message = null
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Accent, unselectedColor = Muted))
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(d.name ?: d.address, color = Fg)
                        if (note != null) Text(note, color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }

        if (s.triggerAddress != null) {
            Text(
                if (associated) "Estado: asociado como dispositivo acompañante" else "Estado: no asociado",
                color = if (associated) Fg else Accent, fontSize = 14.sp,
            )
            if (!cdmAvailable) {
                Info("Este teléfono no ofrece asociación de dispositivos acompañantes: el inicio puede quedar en una notificación.")
            } else if (!associated) {
                Info(
                    "Sin la asociación, Android 12 o superior no deja iniciar la monitorización en segundo plano y solo verás " +
                        "una notificación para tocar. Confirma el diálogo del sistema una vez; necesita la ubicación del teléfono activada.",
                )
                AccentButton("Vincular como dispositivo acompañante") {
                    associate(context, s.triggerAddress!!, onSender = { associateLauncher.launch(IntentSenderRequest.Builder(it).build()) }) {
                        message = "No se pudo asociar: $it"
                    }
                }
            }
        }
        message?.let { Text(it, color = Muted, fontSize = 13.sp) }

        ToggleRow("Abrir el panel al iniciar", s.openDashboard) { v -> scope.launch { prefs.setAutoStartOpenDashboard(v) } }
        ToggleRow("Detener al desconectar el carro (2 min de gracia)", s.stopOnDisconnect) { v ->
            scope.launch { prefs.setAutoStartStopOnDisconnect(v) }
        }

        Info(
            "Límites: no funciona si cierras la app con \"Forzar detención\" (hasta que la vuelvas a abrir). " +
                "En Samsung pon la batería de ThermoGuard en \"Sin restricciones\" y sácala de las apps en suspensión " +
                "(ver la sección de batería del README). Si Android bloquea abrir el panel, la monitorización igual arranca " +
                "y queda en la notificación. El adaptador puede tardar unos segundos tras encender el carro: la app reintenta sola.",
        )
    }
}

@Suppress("DEPRECATION") // onDeviceFound: en API 33+ la llama onAssociationPending por defecto.
private fun associate(context: android.content.Context, address: String, onSender: (IntentSender) -> Unit, onError: (String) -> Unit) {
    val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return onError("servicio no disponible")
    // Direccion exacta de un dispositivo ya emparejado: no hace falta BLUETOOTH_SCAN.
    val request = AssociationRequest.Builder()
        .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
        .setSingleDevice(true)
        .build()
    try {
        cdm.associate(request, object : CompanionDeviceManager.Callback() {
            override fun onDeviceFound(sender: IntentSender) = onSender(sender)
            override fun onFailure(error: CharSequence?) = onError(error?.toString() ?: "error desconocido")
        }, null)
    } catch (e: RuntimeException) {
        onError(e.message ?: e.javaClass.simpleName)
    }
}

@Composable
private fun Info(text: String) = Text(text, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Fg, modifier = Modifier.weight(1f))
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Fg, uncheckedTrackColor = Bg, uncheckedThumbColor = Muted, uncheckedBorderColor = Muted),
        )
    }
}

@Composable
private fun AccentButton(text: String, onClick: () -> Unit) =
    Button(onClick, colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Fg)) { Text(text) }
