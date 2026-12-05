package com.thermoguard.obd

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.ui.connection.ConnectionScreen
import com.thermoguard.obd.ui.dashboard.DashboardScreen
import com.thermoguard.obd.ui.dashboard.DashboardViewModel
import com.thermoguard.obd.ui.dashboard.DrivingModeScreen
import com.thermoguard.obd.ui.dashboard.WarningCard
import com.thermoguard.obd.ui.diagnostics.DiagnosticsScreen
import com.thermoguard.obd.service.MonitoringService
import com.thermoguard.obd.ui.history.HistoryScreen
import com.thermoguard.obd.ui.settings.SettingsScreen
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.ThermoGuardTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = AppPreferences(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(prefs.settings, MonitorRepository.state) { s, st -> s.keepScreenOn && st.running }
                    .distinctUntilChanged()
                    .collect { on ->
                        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
            }
        }
        setContent { ThermoGuardTheme { AppScaffold() } }
    }

    override fun onStart() {
        super.onStart()
        setAppVisible(true)
    }

    override fun onStop() {
        setAppVisible(false)
        super.onStop()
    }

    /** El servicio oculta el overlay mientras la app esta al frente y lo vuelve a mostrar al salir. */
    private fun setAppVisible(visible: Boolean) {
        MonitorRepository.update { it.copy(appVisible = visible) }
        MonitoringService.send(this, MonitoringService.ACTION_SYNC_OVERLAY)
    }
}

enum class Tab(val label: String) { PANEL("Panel"), CONNECTION("Conexión"), HISTORY("Historial"), DIAGNOSTICS("Diagnóstico"), SETTINGS("Ajustes") }

@Composable
fun AppScaffold() {
    val vm: DashboardViewModel = viewModel()
    var tab by rememberSaveable { mutableStateOf(Tab.PANEL) }
    var driving by rememberSaveable { mutableStateOf(false) }

    if (driving) {
        val state by vm.state.collectAsStateWithLifecycle()
        BackHandler { driving = false }
        DrivingModeScreen(state) { driving = false }
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Box(Modifier.size(6.dp).background(if (tab == t) TgTeal else Color.Transparent, CircleShape)) },
                        label = { Text(t.label, fontSize = 11.sp, maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.PANEL -> DashboardScreen(vm, onOpenConnection = { tab = Tab.CONNECTION }, onDrivingMode = { driving = true })
                Tab.CONNECTION -> ConnectionScreen(vm, onStarted = { tab = Tab.PANEL })
                Tab.HISTORY -> HistoryScreen()
                Tab.DIAGNOSTICS -> DiagnosticsScreen()
                Tab.SETTINGS -> SettingsScreen(vm)
            }
        }
    }
}

// ---------- Permiso de notificaciones (Android 13+) ----------

fun notificationsAllowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

/**
 * Devuelve una funcion que ejecuta [action] tras explicar y pedir POST_NOTIFICATIONS una vez por sesion.
 * Si el usuario lo niega, la monitorizacion arranca igual (el panel muestra un aviso).
 */
@Composable
fun rememberNotificationGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pending?.invoke()
        pending = null
    }
    val action = pending
    if (action != null && !asked) {
        AlertDialog(
            onDismissRequest = { asked = true; pending = null; action() },
            title = { Text("Permitir notificaciones") },
            text = { Text("ThermoGuard usa notificaciones para avisarte aunque la app esté en segundo plano, por ejemplo si la temperatura sube o se pierde la lectura. Si no las permites, la monitorización funciona igual pero solo verás los avisos con la app abierta.") },
            confirmButton = {
                Button({ asked = true; launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Continuar") }
            },
            dismissButton = { TextButton({ asked = true; pending = null; action() }) { Text("Ahora no") } },
        )
    }
    return { start ->
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted || asked) {
            start()
        } else {
            pending = start
        }
    }
}

/** Aviso persistente cuando las notificaciones estan bloqueadas. */
@Composable
fun NotificationWarningCard() {
    val context = LocalContext.current
    if (notificationsAllowed(context)) return
    WarningCard(
        "Notificaciones desactivadas",
        "Sin notificaciones ThermoGuard no puede avisarte con la app en segundo plano. La monitorización sigue activa y las alertas se ven en esta pantalla.",
    ) {
        Button({
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        }) { Text("Abrir ajustes de notificaciones") }
    }
}
