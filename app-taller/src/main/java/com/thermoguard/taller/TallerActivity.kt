package com.thermoguard.taller

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.core.bluetooth.BluetoothObdTransport
import com.thermoguard.obd.core.obd.Diagnostics
import com.thermoguard.obd.core.obd.ScanDiff
import com.thermoguard.obd.core.obd.ScanResult

private val Bg = Color(0xFF0B0F14)
private val Card = Color(0xFF151B23)
private val Line = Color(0xFF263040)
private val Teal = Color(0xFF32D9AB)
private val Red = Color(0xFFEF4444)
private val Amber = Color(0xFFFACC15)
private val TextMain = Color(0xFFE8EDF3)
private val TextDim = Color(0xFF98A2B3)

class TallerActivity : ComponentActivity() {
    private val vm: TallerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Teal, background = Bg, surface = Card, onPrimary = Bg)) {
                val s by vm.state.collectAsState()
                Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding()) {
                    when {
                        s.editingNew -> { BackHandler { vm.open(null) }; NewOrderScreen(vm) }
                        s.openOrder != null -> { BackHandler { vm.open(null) }; OrderScreen(s, s.openOrder!!, vm) }
                        else -> OrdersScreen(s, vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun Title(text: String, sub: String? = null) {
    Column(Modifier.padding(bottom = 12.dp)) {
        Text(text, color = TextMain, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        if (sub != null) Text(sub, color = TextDim, fontSize = 13.sp)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).background(Card, RoundedCornerShape(14.dp))
            .border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title.uppercase(), color = TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
        content()
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 3.dp))
}

@Composable
private fun OrdersScreen(s: UiState, vm: TallerViewModel) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Title("Órdenes de trabajo", "Escaneo de diagnóstico de solo lectura · sin conexión")
        Button(vm::newOrder, Modifier.fillMaxWidth().height(52.dp)) { Text("Nueva orden") }
        Spacer(Modifier.height(12.dp))
        if (s.orders.isEmpty()) Text("Aún no hay órdenes. Crea una para escanear un vehículo.", color = TextDim)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.orders, key = { it.id }) { o ->
                Column(
                    Modifier.fillMaxWidth().background(Card, RoundedCornerShape(14.dp)).border(1.dp, Line, RoundedCornerShape(14.dp))
                        .clickable { vm.open(o.id) }.padding(14.dp),
                ) {
                    Text("Orden ${o.number.ifBlank { "sin número" }}" + (o.plate.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                        color = TextMain, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(OrderReport.date(o.createdAt), o.vin.takeIf { it.isNotBlank() }, o.complaint.takeIf { it.isNotBlank() })
                        .joinToString(" · "), color = TextDim, fontSize = 13.sp, maxLines = 2)
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip(if (o.before != null) "Previo hecho" else "Sin escaneo previo", if (o.before != null) Teal else TextDim)
                        Chip(if (o.after != null) "Posterior hecho" else "Sin posterior", if (o.after != null) Teal else TextDim)
                    }
                }
            }
        }
    }
}

@Composable
private fun NewOrderScreen(vm: TallerViewModel) {
    var number by remember { mutableStateOf("") }
    var tech by remember { mutableStateOf("") }
    var complaint by remember { mutableStateOf("") }
    var km by remember { mutableStateOf("") }
    var plate by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Title("Nueva orden", "El VIN se lee del vehículo en el escaneo") }
        item { OutlinedTextField(number, { number = it }, Modifier.fillMaxWidth(), label = { Text("Número de orden") }, singleLine = true) }
        item { OutlinedTextField(plate, { plate = it }, Modifier.fillMaxWidth(), label = { Text("Placa (opcional)") }, singleLine = true) }
        item { OutlinedTextField(km, { km = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text("Kilometraje del tablero") }, singleLine = true) }
        item { OutlinedTextField(tech, { tech = it }, Modifier.fillMaxWidth(), label = { Text("Técnico") }, singleLine = true) }
        item { OutlinedTextField(complaint, { complaint = it }, Modifier.fillMaxWidth(), label = { Text("Queja del cliente") }, minLines = 3) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton({ vm.open(null) }, Modifier.weight(1f).height(52.dp)) { Text("Cancelar") }
                Button({ vm.createOrder(number, tech, complaint, km, plate) }, Modifier.weight(1f).height(52.dp)) { Text("Crear orden") }
            }
        }
    }
}

@Composable
private fun AdapterPicker(s: UiState, vm: TallerViewModel) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf(emptyList<Adapter>()) }
    fun load() {
        devices = BluetoothObdTransport.bondedDevices(ctx).map { Adapter(it.address, runCatching { it.name }.getOrNull() ?: it.address) }
            .sortedByDescending { Regex("OBD|ELM|V-?LINK|VGATE", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }
        open = true
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { load() }
    Box {
        OutlinedButton({
            val needs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            if (needs) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) else load()
        }, Modifier.fillMaxWidth()) { Text("Adaptador: ${s.adapter.name}", color = TextMain) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(Adapter.DEMO.name) }, { vm.selectAdapter(Adapter.DEMO); open = false })
            devices.forEach { d -> DropdownMenuItem({ Text("${d.name}  ${d.address}") }, { vm.selectAdapter(d); open = false }) }
            if (devices.isEmpty()) DropdownMenuItem({ Text("Sin adaptadores emparejados: emparéjalo en Ajustes > Bluetooth", color = TextDim) }, { open = false })
        }
    }
}

@Composable
private fun OrderScreen(s: UiState, o: WorkOrder, vm: TallerViewModel) {
    val ctx = LocalContext.current
    var vin by remember(o.id, o.vin) { mutableStateOf(o.vin) }
    var confirmDelete by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
        item {
            Title("Orden ${o.number.ifBlank { "sin número" }}", listOfNotNull(OrderReport.date(o.createdAt),
                o.plate.takeIf { it.isNotBlank() }, o.odometerKm.takeIf { it.isNotBlank() }?.let { "$it km" }).joinToString(" · "))
        }
        item {
            Section("Vehículo") {
                OutlinedTextField(vin, { vin = it.uppercase().take(17); vm.updateVin(o.id, vin) }, Modifier.fillMaxWidth(),
                    label = { Text("VIN") }, singleLine = true,
                    supportingText = {
                        val year = Diagnostics.vinModelYear(vin, java.time.Year.now().value)
                        Text(if (vin.length == 17 && year != null) "Modelo $year (posición 10 del VIN)" else "Se completa solo si el vehículo lo entrega (0902)")
                    })
                if (o.complaint.isNotBlank()) Text("Queja: ${o.complaint}", color = TextMain)
                if (o.technician.isNotBlank()) Text("Técnico: ${o.technician}", color = TextDim)
            }
        }
        item {
            Section("Escaneo") {
                AdapterPicker(s, vm)
                if (s.scanning != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(s.step, color = TextMain)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ vm.scan(ScanKind.BEFORE) }, Modifier.weight(1f).height(52.dp)) { Text(if (o.before == null) "Escaneo previo" else "Repetir previo") }
                        Button({ vm.scan(ScanKind.AFTER) }, Modifier.weight(1f).height(52.dp), enabled = o.before != null) {
                            Text(if (o.after == null) "Escaneo posterior" else "Repetir posterior")
                        }
                    }
                }
                s.error?.let { Text(it, color = Red, modifier = Modifier.clickable { vm.clearError() }) }
                Text("Solo lectura: la app no borra códigos ni activa componentes.", color = TextDim, fontSize = 12.sp)
            }
        }
        if (o.before != null && o.after != null) item { DiffSection(ScanDiff.of(o.before, o.after)) }
        o.after?.let { item { ScanSections("Posterior", it) } }
        o.before?.let { item { ScanSections("Previo", it) } }
        item {
            Spacer(Modifier.height(8.dp))
            Button({
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Orden ${o.number}").putExtra(Intent.EXTRA_TEXT, OrderReport.text(o))
                ctx.startActivity(Intent.createChooser(send, "Compartir informe"))
            }, Modifier.fillMaxWidth().height(52.dp), enabled = o.before != null) { Text("Compartir informe") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ vm.open(null) }) { Text("Volver") }
                TextButton({ if (confirmDelete) vm.deleteOrder(o.id) else confirmDelete = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = Red)) { Text(if (confirmDelete) "Toca otra vez para borrar" else "Borrar orden") }
            }
        }
    }
}

@Composable
private fun DiffSection(d: ScanDiff) {
    Section("Cambios entre escaneos") {
        if (d.isEmpty) Text("Sin cambios entre el escaneo previo y el posterior.", color = TextMain)
        d.newCodes.forEach { Text("Código nuevo: ${OrderReport.dtcLine(it)}", color = Red) }
        d.clearedCodes.forEach { Text("Ya no aparece: ${OrderReport.dtcLine(it)}", color = Teal) }
        d.monitorsCompleted.forEach { Text("Monitor completado: $it", color = Teal) }
        d.monitorsNowIncomplete.forEach { Text("Monitor incompleto: $it", color = Amber) }
        d.testsNowPassing.forEach { Text("Prueba que ahora pasa: ${it.midName}", color = Teal) }
        d.testsNowFailing.forEach { Text("Prueba que ahora falla: ${it.midName}", color = Red) }
    }
}

@Composable
private fun CodeList(title: String, codes: List<String>?, color: Color) {
    when {
        codes == null -> Text("$title: no soportado", color = TextDim)
        codes.isEmpty() -> Text("$title: ninguno", color = TextDim)
        else -> {
            Text(title, color = TextMain, fontWeight = FontWeight.SemiBold)
            codes.forEach { Text(OrderReport.dtcLine(it), color = color) }
        }
    }
}

@Composable
private fun ScanSections(label: String, r: ScanResult) {
    Section("Escaneo $label · ${OrderReport.date(r.at)}") {
        r.readiness?.let { Chip(if (it.milOn) "Testigo (MIL) ENCENDIDO" else "Testigo (MIL) apagado", if (it.milOn) Red else Teal) }
        CodeList("Almacenados", r.stored, Red)
        CodeList("Pendientes", r.pending, Amber)
        CodeList("Permanentes", r.permanent, Red)
        Text(listOfNotNull(r.adapter, r.protocol?.let { "protocolo $it" }, r.ecuName).joinToString(" · "), color = TextDim, fontSize = 12.sp)
        r.notes.forEach { Text(it, color = Amber, fontSize = 13.sp) }
    }
    Section("Readiness $label") {
        val rd = r.readiness
        if (rd == null) Text("No soportado", color = TextDim)
        else rd.monitors.forEach { m ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(m.name, color = TextMain)
                Text(if (m.complete) "Completo" else "Incompleto", color = if (m.complete) Teal else Amber)
            }
        }
    }
    Section("Freeze frame $label") {
        val f = r.freezeFrame
        if (f == null) Text("Sin datos", color = TextDim)
        else {
            f.dtc?.let { Text("Lo guardó $it", color = TextMain, fontWeight = FontWeight.SemiBold) }
            f.values.forEach { v ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(v.name, color = TextDim)
                    Text(v.value, color = TextMain, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
    Section("Modo 06 $label") {
        val l = r.mode06
        if (l == null) Text("No soportado (o protocolo no CAN)", color = TextDim)
        else {
            Text("${l.size} pruebas, ${l.count { !it.passed }} fuera de límite. Valores crudos: la escala depende de la unidad (UASID).",
                color = TextDim, fontSize = 12.sp)
            l.forEach { t ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${t.midName} · ${"%02X".format(t.tid)}", color = TextMain, modifier = Modifier.weight(1f))
                    Text("${t.value} [${t.min}, ${t.max}]", color = if (t.passed) TextDim else Red, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
