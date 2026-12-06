package com.thermoguard.obd.ui.lab

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.Role
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.TgIcon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.core.obd.lab.CandidateState
import com.thermoguard.obd.core.obd.lab.LabCandidate
import com.thermoguard.obd.core.obd.lab.LabClassifier
import com.thermoguard.obd.core.obd.lab.LabExport
import com.thermoguard.obd.core.obd.lab.LabEcu
import com.thermoguard.obd.core.obd.lab.LabMarker
import com.thermoguard.obd.core.obd.lab.LabPoint
import com.thermoguard.obd.core.obd.lab.LabSafety
import com.thermoguard.obd.core.obd.lab.ManualValidation
import com.thermoguard.obd.core.obd.lab.MarkerType
import com.thermoguard.obd.core.obd.lab.MazdaLabCatalog
import com.thermoguard.obd.core.obd.lab.ValidationStatus
import com.thermoguard.obd.core.obd.lab.hex
import com.thermoguard.obd.data.repository.MazdaLabRepository
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.ui.components.RowDivider
import com.thermoguard.obd.ui.components.ScreenTitle
import com.thermoguard.obd.ui.history.SimBadge
import com.thermoguard.obd.ui.history.Tg
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.glass
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Laboratorio de PID Mazda: identifica la ECU, prueba los candidatos del catalogo (OBDb) y deja monitorear
 * los que respondan junto con el sondeo normal. Nada aqui esta validado; solo el usuario puede marcarlo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MazdaPidLabScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val monitor by MonitorRepository.state.collectAsStateWithLifecycle()
    val lab by MazdaLabRepository.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = if (monitor.now > 0) monitor.now else System.currentTimeMillis()
    val block = MazdaLabRepository.blockReason(monitor, now)
    val base = MazdaLabRepository.baseSample(monitor, now)
    val parked = LabSafety.parkedReason(base.speedKmh) == null
    var selected by remember { mutableStateOf(setOf<String>()) }
    var exporting by remember { mutableStateOf(false) }

    /** Escribe el archivo y abre el selector de compartir, como "Compartir CSV" del Historial. */
    fun share(json: Boolean) = scope.launch {
        exporting = true
        runCatching { MazdaLabRepository.export(context, monitor.simulated, json) }
            .onSuccess { uri ->
                val send = Intent(Intent.ACTION_SEND).setType(if (json) "application/json" else "text/csv")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, "Evidencia Mazda PID Lab")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri("", uri)
                context.startActivity(Intent.createChooser(send, "Compartir evidencia"))
            }
            .onFailure { Toast.makeText(context, "No se pudo exportar: ${it.message}", Toast.LENGTH_LONG).show() }
        exporting = false
    }
    val hasEvidence = lab.evidence.isNotEmpty() || lab.markers.isNotEmpty()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        ScreenTitle("Mazda PID Lab", "Experimental", trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (monitor.simulated) SimBadge()
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                    Text("ADAPTADOR", style = LabelCaps, color = Tg.TextSecondary)
                    Text(lab.identification?.adapter ?: monitor.deviceName ?: "ELM327", color = Tg.Text, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
                TextButton(onClick = onBack) { Text("Volver") }
            }
        })

        // Tarjeta del vehiculo: identidad, modo y avisos; "Identificar ECU" vive aqui.
        Column(Modifier.fillMaxWidth().glass().padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Mazda 3 BL · MZR 2.0", color = Tg.Text, style = MaterialTheme.typography.titleLarge)
                    Text("Descubrimiento de parámetros propietarios", color = Tg.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                    Text("MODO DIAGNÓSTICO", style = LabelCaps, color = Tg.TextSecondary, modifier = Modifier.padding(top = 6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(Tg.Teal, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("Solo lectura", color = Tg.Teal, style = MaterialTheme.typography.labelLarge)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                NotValidatedTag()
                Spacer(Modifier.width(10.dp))
                Text("Ningún parámetro está validado en este vehículo", color = Tg.Text, style = MaterialTheme.typography.bodySmall)
            }
            Note("Una respuesta positiva solo confirma que el módulo contesta al identificador, no su significado ni su fórmula. NO DATA no prueba que no exista.")
            Note("Solo con el vehículo estacionado (velocidad 0). Se suspende al moverse, al perder la comunicación o con la temperatura " +
                "en advertencia. Valide con lo que ocurre solo (ventilador o A/C que se encienden, multímetro, FORScan); nunca fuerce temperaturas altas.")
            if (block != null) Text("No disponible ahora: $block", color = Tg.Orange, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            if (lab.identification?.physicalAddressingHonored == false) {
                Text(LabExport.PHYSICAL_HEADER_NOTE, color = Tg.Yellow, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            }
            OutlinedButton(
                onClick = { MazdaLabRepository.update { it.requestIdentify(MazdaLabRepository.blockReason(MonitorRepository.state.value, System.currentTimeMillis())) } },
                enabled = block == null && !lab.active, modifier = Modifier.padding(top = 8.dp).height(48.dp),
            ) { Text("Identificar ECU") }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("CANDIDATOS (${MazdaLabCatalog.candidates.size})", style = LabelCaps, color = Tg.TextSecondary, modifier = Modifier.padding(start = 6.dp))
            for (c in MazdaLabCatalog.candidates) {
                CandidateCard(
                    c, lab.candidates[c.key], lab.status(c.key), lab.validations[c.key],
                    checked = c.key in selected,
                    onCheck = { on -> selected = if (on) selected + c.key else selected - c.key },
                    onValidate = { note -> MazdaLabRepository.update { it.markValidated(c.key, note, System.currentTimeMillis()) } },
                    onClear = { MazdaLabRepository.update { it.clearValidation(c.key) } },
                )
            }
            Note("Toque una tarjeta para ver el valor experimental y el inspector hexadecimal. Fuente: OBDb Mazda-3 (${MazdaLabCatalog.OBDB_LICENSE}), " +
                "commit ${MazdaLabCatalog.OBDB_COMMIT.take(7)}. La demanda del electroventilador es la orden de la PCM, no sus RPM físicas.")
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (lab.total > 0) {
                LinearProgressIndicator(progress = { lab.done.toFloat() / lab.total }, modifier = Modifier.fillMaxWidth(), color = Tg.Teal)
                Text("${lab.mode.label} · paso ${lab.done} de ${lab.total} · ${lab.positives} con respuesta positiva", color = Tg.TextSecondary,
                    style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular))
            }
            lab.message?.let { Text(it, color = Tg.Yellow, style = MaterialTheme.typography.bodyMedium) }
            if (lab.active) {
                OutlinedButton(onClick = { MazdaLabRepository.update { it.stop("Detenido por el usuario") } }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Detener (${lab.mode.label.lowercase()})")
                }
            } else {
                Button(
                    onClick = { MazdaLabRepository.update { it.requestDiscovery(MazdaLabRepository.blockReason(MonitorRepository.state.value, System.currentTimeMillis())) } },
                    enabled = block == null,
                    colors = ButtonDefaults.buttonColors(containerColor = Tg.Teal, contentColor = Tg.Background),
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("Validar candidatos Mazda", fontWeight = FontWeight.Bold) }
            }
            OutlinedButton(onClick = { share(json = true) }, enabled = !exporting && hasEvidence, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                LineIcon(TgIcon.FILE, color = if (!exporting && hasEvidence) Tg.Text else Tg.TextSecondary, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("Exportar evidencia JSON")
            }
            TextButton(onClick = { share(json = false) }, enabled = !exporting && hasEvidence, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Exportar también en CSV")
            }
            Note("El JSON lleva cada respuesta hexadecimal original, los errores, los marcadores, el catálogo con sus fuentes y la identificación. Sin VIN. " +
                "Los datos se pierden al cerrar la app si no se exportan.")
        }

        lab.identification?.let { id ->
            LabCard("Identificación de la ECU") {
                for (e in id.entries) {
                    Text(e.step.label, color = Tg.Text, style = MaterialTheme.typography.bodyMedium)
                    Text(e.decoded, color = if (e.ok) Tg.Teal else Tg.Orange, style = MaterialTheme.typography.bodySmall)
                    RawText(e.raw)
                    RowDivider()
                }
                for (ecu in LabEcu.entries) {
                    Text("${ecu.label} ${ecu.requestHeader} → ${ecu.responseHeader}: " + if (id.verified(ecu)) "direccionamiento verificado" else "no verificado (no se le pregunta)",
                        color = if (id.verified(ecu)) Tg.Teal else Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
                Text("Cabecera física respetada: " + when (id.physicalAddressingHonored) { true -> "sí"; false -> "no (ver nota)"; null -> "sin comprobar" },
                    color = if (id.physicalAddressingHonored == false) Tg.Yellow else Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
                Note("El VIN no se lee.")
            }
        }

        LabCard("Tablero: ventilador y A/C (experimental)") {
            val e = monitor.experimental
            fun label(st: com.thermoguard.obd.core.obd.ExperimentalGate.Status) = when (st) {
                com.thermoguard.obd.core.obd.ExperimentalGate.Status.ACTIVE -> "en el sondeo del tablero"
                com.thermoguard.obd.core.obd.ExperimentalGate.Status.NO_READING -> "sin lectura de la PCM (fuera del sondeo en esta conexión)"
                com.thermoguard.obd.core.obd.ExperimentalGate.Status.NOT_PROBED -> "sin probar en esta conexión"
            }
            Text("FAN_DUTY (2203B9): ${label(e.fanStatus)}", color = Tg.Text, style = MaterialTheme.typography.bodyMedium)
            Text("AC_STATE (22099B): ${label(e.acStatus)}", color = Tg.Text, style = MaterialTheme.typography.bodyMedium)
            e.calibration?.let { Text("Calibración PCM: $it (los DID que respondan se recuerdan solo para esta calibración)", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall) }
            Note("Entran al sondeo del tablero solo tras una respuesta positiva; con tres fallos seguidos salen hasta reconectar o reintentar. Nunca deciden alertas.")
            OutlinedButton(
                onClick = { com.thermoguard.obd.service.MonitoringService.send(context, com.thermoguard.obd.service.MonitoringService.ACTION_RETRY_EXPERIMENTAL) },
                enabled = monitor.ecuOnline, modifier = Modifier.padding(top = 8.dp).height(48.dp),
            ) { Text("Reintentar lectura en el tablero") }
        }

        LabCard("Prueba guiada: validación A/C y ventilador") {
            GuidedTestSection(lab, monitor, block)
        }

        LabCard("Monitoreo en vivo") {
            Note("Un candidato cada 2 s como máximo, intercalado con el sondeo normal; el refrigerante conserva la prioridad.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { MazdaLabRepository.update { it.startLive(selected, MazdaLabRepository.blockReason(MonitorRepository.state.value, System.currentTimeMillis())) } },
                    enabled = block == null && !lab.active && selected.isNotEmpty(), modifier = Modifier.height(52.dp)) { Text("Monitorear (${selected.size})") }
                if (lab.active) OutlinedButton(onClick = { MazdaLabRepository.update { it.stop("Detenido por el usuario") } }, modifier = Modifier.height(52.dp)) { Text("Detener") }
            }
            Spacer(Modifier.height(8.dp))
            val extra = MazdaLabCatalog.candidates.filter { it.key in lab.live || it.key in selected }.flatMap { c ->
                c.signals.map { sig -> Series("${c.key} ${sig.id} (${sig.unit})", Tg.Yellow) { p -> p.values["${c.key}.${sig.id}"] } }
            }
            LabCharts(lab.points, extra, lab.markers)
        }

        LabCard("Marcadores manuales (estacionado)") {
            if (!parked) Text("Solo con el vehículo detenido: ${LabSafety.parkedReason(base.speedKmh)}", color = Tg.Orange, style = MaterialTheme.typography.bodySmall)
            fun mark(type: MarkerType, value: Double? = null, text: String? = null) =
                MazdaLabRepository.update { it.addMarker(type, value, text, MazdaLabRepository.baseSample(MonitorRepository.state.value, System.currentTimeMillis()), System.currentTimeMillis()) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(MarkerType.FAN_ON to "Ventilador ON", MarkerType.FAN_OFF to "Ventilador OFF", MarkerType.AC_ON to "A/C ON", MarkerType.AC_OFF to "A/C OFF").forEach { (t, label) ->
                    OutlinedButton(onClick = { mark(t) }, enabled = parked) { Text(label) }
                }
            }
            var meter by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(meter, { meter = it }, label = { Text("Multímetro (V)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { mark(MarkerType.MULTIMETER, meter.replace(',', '.').toDoubleOrNull()); meter = "" },
                    enabled = parked && meter.replace(',', '.').toDoubleOrNull() != null) { Text("Guardar") }
            }
            var note by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(note, { note = it }, label = { Text("Observación del mecánico") }, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { mark(MarkerType.MECHANIC_NOTE, text = note); note = "" }, enabled = parked && note.isNotBlank()) { Text("Guardar") }
            }
            Note("El marcador del ventilador es lo que usted ve u oye; FAN_DUTY y FAN1/2/3_SW son órdenes de la PCM. Se guardan con la hora para compararlos en la gráfica.")
            Note("A/C ON y OFF son su observación del climatizador. El estado del compresor (099B, relé 1101) y la solicitud (1104) son lecturas de la PCM, sin validar.")
            lab.markers.takeLast(8).reversed().forEach { m ->
                Text("${time(m.at)} · ${m.type.label}" + (m.value?.let { " %.2f".format(Locale.US, it) } ?: "") + (m.text?.let { ": $it" } ?: ""),
                    color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular))
            }
        }

    }
}


@Composable
private fun CandidateCard(
    c: LabCandidate, st: CandidateState?, status: ValidationStatus, validation: ManualValidation?,
    checked: Boolean, onCheck: (Boolean) -> Unit, onValidate: (String) -> Unit, onClear: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val r = st?.result
    Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = if (open) "Cerrar detalle" else "Ver detalle") { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).background(Tg.Background, CircleShape), contentAlignment = Alignment.Center) {
                LineIcon(iconFor(c), color = Tg.Silver, size = 22.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name, color = Tg.Text, style = MaterialTheme.typography.titleSmall)
                Text(c.command, color = Tg.Cold, style = MaterialTheme.typography.bodyMedium.merge(Tg.Tabular))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(statusText(status), color = statusColor(status), style = MaterialTheme.typography.labelLarge)
                // Decodificado no es validado: la etiqueta acompana al estado.
                if (status == ValidationStatus.CANDIDATE_DECODED || status == ValidationStatus.POSITIVE_RESPONSE) {
                    Spacer(Modifier.height(4.dp))
                    NotValidatedTag()
                }
            }
        }
        if (open) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${c.ecu.label} ${c.ecu.requestHeader} → ${c.ecu.responseHeader}", color = Tg.TextSecondary,
                    style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular), modifier = Modifier.weight(1f))
                // La cabecera ya muestra NO VALIDADO cuando hay respuesta: no se repite.
                if (validation != null) Tag("VALIDADO A MANO", Tg.Teal)
                else if (status != ValidationStatus.CANDIDATE_DECODED && status != ValidationStatus.POSITIVE_RESPONSE) NotValidatedTag()
            }
            r?.detail?.let { Text(it, color = statusColor(status), style = MaterialTheme.typography.bodySmall) }
            for (s in c.signals) {
                val v = r?.takeIf { it.status == ValidationStatus.CANDIDATE_DECODED }?.values?.get(s.id)
                Text("${s.id}: " + (v?.let { "%.2f %s".format(Locale.US, it, s.unit) } ?: "sin valor"),
                    color = if (v != null) Tg.Yellow else Tg.TextSecondary, style = MaterialTheme.typography.bodyLarge.merge(Tg.Tabular))
                Text("Fórmula experimental: ${s.formula} (${s.position})", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            st?.frequencyHz?.let { Text("Actualización: cada %.1f s".format(Locale.US, 1 / it), color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall) }
            c.acRole?.let { Text("Mide: ${it.label}", color = Tg.Cold, style = MaterialTheme.typography.bodySmall) }
            if (!c.pollable) Text("Solo descubrimiento: nunca entra al sondeo periódico, al monitoreo en vivo ni a la prueba guiada.", color = Tg.Orange, style = MaterialTheme.typography.bodySmall)
            if (c.outsideBlGeneration) Text("OBDb lo filtra a otra generación: ${c.obdbFilter}", color = Tg.Orange, style = MaterialTheme.typography.bodySmall)
            Text("OBDb en años del BL: ${c.blEvidence}", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
            if (c.note.isNotEmpty()) Text(c.note, color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
            Text(c.source, color = Tg.Grey, style = MaterialTheme.typography.labelSmall)
            if (status.responded && c.pollable) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, onCheck)
                    Text("Monitorear en vivo", color = Tg.Text, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (st != null) HexInspector(st) else Text("Sin consultar todavía: el inspector aparece con la primera respuesta.", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
            if (validation != null) {
                Text("Validado a mano el ${time(validation.at)}: ${validation.note}", color = Tg.Teal, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onClear) { Text("Quitar validación") }
            } else if (status.responded) {
                OutlinedTextField(note, { note = it }, label = { Text("Nota: con qué se contrastó (multímetro, FORScan...)") }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { onValidate(note); note = "" }, enabled = note.isNotBlank()) { Text("Marcar como validado en el vehículo") }
            }
        }
    }
}

@Composable
private fun HexInspector(st: CandidateState) {
    val r = st.result
    Column(Modifier.fillMaxWidth().background(Tg.Background, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("TRAMA ORIGINAL", style = LabelCaps, color = Tg.TextSecondary)
        RawText(st.raw)
        if (r.frames.isNotEmpty()) {
            Text("TRAMAS CAN", style = LabelCaps, color = Tg.TextSecondary)
            r.frames.forEach { f ->
                Mono("${f.header} | PCI %02X | %s".format(f.bytes.first(), f.bytes.drop(1).hex()))
            }
        }
        r.message?.let {
            Text("MENSAJE REENSAMBLADO", style = LabelCaps, color = Tg.TextSecondary)
            Mono(it.hex())
        }
        r.payload?.let { p ->
            Text("PAYLOAD (BYTES)", style = LabelCaps, color = Tg.TextSecondary)
            Mono(p.mapIndexed { i, b -> "${'A' + i}=0x%02X (%d)".format(b, b) }.joinToString("  "))
        }
        r.nrc?.let { Mono("NRC 0x%02X %s".format(it, LabClassifier.nrcName(it))) }
    }
}

@Composable
private fun RawText(raw: String) = Mono(raw.replace("\r", "⏎").ifEmpty { "(vacía)" })

@Composable
private fun Mono(text: String) = Text(text, color = Tg.Text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))

@Composable
private fun NotValidatedTag() = Tag("NO VALIDADO", Tg.Orange)

@Composable
private fun Tag(text: String, color: Color) = Text(
    text, color = Tg.Background, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.2.sp,
    modifier = Modifier.background(color, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
)

/** Estado corto de la tarjeta; el detalle (NRC, error del adaptador) va al expandir. */
private fun statusText(s: ValidationStatus) = when (s) {
    ValidationStatus.NOT_TESTED -> "Pendiente"
    ValidationStatus.POSITIVE_RESPONSE -> "Responde"
    ValidationStatus.CANDIDATE_DECODED -> "Decodificado"
    ValidationStatus.NEGATIVE_RESPONSE -> "Respuesta negativa"
    ValidationStatus.NO_DATA -> "Sin datos"
    ValidationStatus.TIMEOUT, ValidationStatus.ADAPTER_ERROR, ValidationStatus.INVALID_PAYLOAD -> "Error"
    ValidationStatus.VEHICLE_VALIDATED -> "Validado en el vehículo"
}

private fun statusColor(s: ValidationStatus) = when (s) {
    ValidationStatus.NOT_TESTED, ValidationStatus.NO_DATA -> Tg.Grey
    ValidationStatus.POSITIVE_RESPONSE, ValidationStatus.CANDIDATE_DECODED, ValidationStatus.VEHICLE_VALIDATED -> Tg.Teal
    ValidationStatus.NEGATIVE_RESPONSE -> Tg.Orange
    ValidationStatus.TIMEOUT, ValidationStatus.ADAPTER_ERROR, ValidationStatus.INVALID_PAYLOAD -> Tg.Critical
}

private fun iconFor(c: LabCandidate): TgIcon = when (c.id) {
    0x03B9, 0x1103, 0x0967 -> TgIcon.FAN
    0x16E9, 0x0968 -> TgIcon.BOLT
    0x16E8 -> TgIcon.TREND
    else -> if (c.acRole != null) TgIcon.SNOW else TgIcon.THERMO
}

private fun time(ms: Long) = SimpleDateFormat("HH:mm:ss", Locale("es", "CO")).format(Date(ms))

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = Tg.TextSecondary, modifier = Modifier.padding(top = 4.dp))

@Composable
private fun LabCard(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = LabelCaps, color = Tg.TextSecondary, modifier = Modifier.padding(start = 6.dp))
        Column(Modifier.fillMaxWidth().glass().padding(18.dp)) { content() }
    }
}

/** Una serie de la grafica: etiqueta, color y como sacar su valor de cada punto. */
class Series(val label: String, val color: Color, val pick: (LabPoint) -> Double?)

private val BASE_SERIES = listOf(
    Series("Refrigerante (°C)", Tg.Critical) { it.base.coolantC },
    Series("RPM", Tg.Silver) { it.base.rpm },
    Series("Velocidad (km/h)", Tg.Cold) { it.base.speedKmh },
    Series("Carga (%)", Tg.Grey) { it.base.loadPct },
    Series("ECU 0142 (V)", Tg.Teal) { it.base.ecuV },
    Series("Adaptador ATRV (V)", Tg.Cold) { it.base.atrvV },
)

/**
 * Pistas apiladas con el mismo eje de tiempo (sincronizadas), al estilo de ElectricalChart: linea con puntos,
 * hueco que corta la linea y marcadores manuales como lineas verticales en todas las pistas.
 */
@Composable
private fun LabCharts(points: List<LabPoint>, extra: List<Series>, markers: List<LabMarker>) {
    if (points.isEmpty()) {
        Text("Sin datos en vivo todavía. Elija candidatos que respondieron y pulse Monitorear.", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
        return
    }
    val times = points.map { it.t } + markers.map { it.at }.filter { it >= points.first().t }
    val t0 = times.min()
    val t1 = maxOf(times.max(), t0 + 1)
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Tg.TextSecondary, fontSize = 10.sp, fontFeatureSettings = "tnum")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (s in extra + BASE_SERIES) {
            val pts = points.mapNotNull { p -> s.pick(p)?.let { p.t to it } }
            Canvas(Modifier.fillMaxWidth().height(64.dp)) {
                val left = 34.dp.toPx()
                val w = size.width - left
                val h = size.height - 4.dp.toPx()
                fun x(t: Long) = left + (t - t0).toFloat() / (t1 - t0) * w
                for (m in markers) {
                    if (m.at !in t0..t1) continue
                    val col = when (m.type) { MarkerType.FAN_ON, MarkerType.FAN_OFF -> Tg.Teal; MarkerType.AC_ON, MarkerType.AC_OFF -> Tg.Cold; else -> Tg.Yellow }
                    drawLine(col.copy(alpha = if (m.type == MarkerType.FAN_OFF || m.type == MarkerType.AC_OFF) 0.35f else 0.7f), Offset(x(m.at), 0f), Offset(x(m.at), h), 1.dp.toPx())
                }
                drawText(measurer, s.label, Offset(left + 4.dp.toPx(), 0f), labelStyle.copy(color = s.color))
                if (pts.isNotEmpty()) {
                    val lo = pts.minOf { it.second }
                    val hi = maxOf(pts.maxOf { it.second }, lo + 1e-6)
                    fun y(v: Double) = (h - (v - lo) / (hi - lo) * (h - 14.dp.toPx())).toFloat()
                    val path = Path()
                    pts.forEachIndexed { i, (t, v) ->
                        if (i == 0 || t - pts[i - 1].first > GAP_MS) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v))
                        drawCircle(s.color, 1.6.dp.toPx(), Offset(x(t), y(v)))
                    }
                    drawPath(path, s.color.copy(alpha = 0.8f), style = Stroke(1.4.dp.toPx()))
                    drawText(measurer, "%.1f".format(Locale.US, hi), Offset(0f, 10.dp.toPx()), labelStyle)
                    drawText(measurer, "%.1f".format(Locale.US, lo), Offset(0f, h - 12.sp.toPx()), labelStyle)
                }
                drawLine(Tg.TextSecondary.copy(alpha = 0.3f), Offset(left, h), Offset(size.width, h), 1f)
            }
        }
        Text("Mismo eje de tiempo en todas las pistas. Líneas verticales: marcadores (verde ventilador, azul A/C, amarillo multímetro u observación; tenue = apagado).",
            color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

private const val GAP_MS = 10_000L
