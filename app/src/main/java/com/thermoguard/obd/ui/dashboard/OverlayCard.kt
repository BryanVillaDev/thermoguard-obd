package com.thermoguard.obd.ui.dashboard

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.core.alerts.AlertDecision
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.telemetry.Availability
import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.core.thermal.ThermalStatus
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.data.repository.ChartPoint
import com.thermoguard.obd.data.repository.ConnectionPhase
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.NotificationWarningCard
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.NumberHuge
import com.thermoguard.obd.ui.theme.NumberLarge
import com.thermoguard.obd.ui.theme.NumberMedium
import com.thermoguard.obd.ui.theme.REFERENCE_DISCLAIMER
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgOutline
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgSurface
import com.thermoguard.obd.ui.theme.TgSurfaceHigh
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import com.thermoguard.obd.ui.theme.ThermoGuardLogo
import com.thermoguard.obd.ui.theme.labelEs
import com.thermoguard.obd.ui.theme.severityColor
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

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
    SectionCard("Indicador flotante") {
        Text("Muestra la temperatura encima de otras apps, por ejemplo el navegador.", color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium)
        SwitchRow("Mostrar indicador flotante", settings.overlayEnabled) { on ->
            when {
                !on -> vm.setOverlayEnabled(false)
                Settings.canDrawOverlays(context) -> vm.setOverlayEnabled(true)
                else -> { explain = true }
            }
        }
        if (showLockToggle) {
            SwitchRow("Modo configuración: permite arrastrar", !settings.overlayLocked) { drag ->
                vm.updateOverlay { setOverlayLocked(!drag) }
            }
            Text("Desactívalo al conducir: así el indicador no recibe toques.", color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)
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
    }
}
