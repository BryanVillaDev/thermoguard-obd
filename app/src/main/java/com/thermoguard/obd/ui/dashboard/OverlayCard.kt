package com.thermoguard.obd.ui.dashboard

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.overlay.OverlayBubbleView
import com.thermoguard.obd.overlay.OverlayItem
import com.thermoguard.obd.overlay.OverlayModel
import com.thermoguard.obd.overlay.OverlaySize
import kotlin.math.roundToInt

/** Todos los ajustes del indicador flotante. [showLockToggle] se conserva por compatibilidad; el fijado siempre se muestra. */
@Composable
fun OverlayControls(vm: DashboardViewModel, settings: AppSettings, permissionMissing: Boolean, showLockToggle: Boolean = false) {
    val context = LocalContext.current
    var explain by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) {
            explain = false
            vm.setOverlayEnabled(true)
        }
    }
    // Opacidad local mientras se arrastra el control; se guarda al soltar.
    var opacity by remember(settings.overlayOpacity) { mutableFloatStateOf(settings.overlayOpacity.toFloat()) }

    SectionCard("Indicador flotante") {
        SecondaryText("Muestra la temperatura encima de otras apps, por ejemplo Google Maps o Waze.")
        SwitchRow("Mostrar indicador flotante", settings.overlayEnabled) { on ->
            when {
                !on -> vm.setOverlayEnabled(false)
                Settings.canDrawOverlays(context) -> vm.setOverlayEnabled(true)
                else -> { explain = true }
            }
        }
        if (explain || permissionMissing) {
            WarningCard(
                "Falta el permiso de superposición",
                "Android exige autorizar \"Mostrar sobre otras apps\" para ThermoGuard. Se abrirá la pantalla del sistema: activa el permiso y vuelve.",
            ) {
                Button({
                    launcher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                }) { Text("Abrir permiso") }
            }
        }
        SwitchRow("Fijar posición (modo conducción, no recibe toques)", settings.overlayLocked) { lock ->
            vm.updateOverlay { setOverlayLocked(lock) }
        }
        SecondaryText("Arrástralo con el dedo para moverlo; se ajusta al borde. Tócalo para abrir ThermoGuard. Fíjalo antes de conducir.")

        OverlayPreview(vm, settings, opacity.roundToInt())

        ItemChips("Temperatura", OverlayItem.TEMPERATURE, settings.overlayItems, vm)
        ItemChips("Vehículo", OverlayItem.VEHICLE, settings.overlayItems, vm)
        ItemChips("Experimental", OverlayItem.EXPERIMENTAL, settings.overlayItems, vm)
        SecondaryText("Demanda de la PCM al electroventilador y compresor del A/C: lecturas experimentales sin validar, solo si la PCM respondió.")

        Text("Tamaño", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverlaySize.entries.forEach { size ->
                FilterChip(
                    selected = settings.overlaySize == size,
                    onClick = { vm.updateOverlay { setOverlaySize(size) } },
                    label = { Text(size.label) },
                )
            }
        }

        Text("Opacidad del fondo: ${opacity.roundToInt()} %", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = opacity,
            onValueChange = { opacity = it },
            valueRange = 60f..100f,
            steps = 7,
            onValueChangeFinished = { vm.updateOverlay { setOverlayOpacity(opacity.roundToInt()) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemChips(title: String, items: List<OverlayItem>, selected: Set<OverlayItem>, vm: DashboardViewModel) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            val on = item in selected
            FilterChip(
                selected = on,
                onClick = { vm.updateOverlay { setOverlayItems(if (on) selected - item else selected + item) } },
                label = { Text(item.label) },
            )
        }
    }
}

/** Vista previa con la misma vista del overlay real (que se oculta mientras la app esta al frente). */
@Composable
private fun OverlayPreview(vm: DashboardViewModel, settings: AppSettings, opacity: Int) {
    val state by vm.state.collectAsStateWithLifecycle()
    val model = OverlayModel.from(state, settings.overlayItems)
    // Fondo que imita un mapa para juzgar la opacidad.
    Box(
        Modifier.fillMaxWidth().background(Color(0xFF3A4A56), RoundedCornerShape(12.dp)).padding(16.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        AndroidView(
            factory = { OverlayBubbleView(it) },
            update = { v ->
                v.configure(settings.overlaySize.scale, opacity)
                v.setModel(model)
            },
        )
    }
}
