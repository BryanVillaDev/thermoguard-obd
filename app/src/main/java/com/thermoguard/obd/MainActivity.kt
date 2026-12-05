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
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.TgCrimsonBright
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.ThermoGuardLogo
import com.thermoguard.obd.ui.theme.glass
import com.thermoguard.obd.ui.theme.tgCanvas
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import com.thermoguard.obd.ui.theme.ThermoGuardTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Iconos claros en las barras del sistema: la app es siempre oscura.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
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

enum class Tab(val label: String, val icon: TgIcon) {
    PANEL("Inicio", TgIcon.GAUGE),
    CONNECTION("Conexión", TgIcon.LINK),
    HISTORY("Historial", TgIcon.HISTORY),
    DIAGNOSTICS("Diagnóstico", TgIcon.DIAG),
    SETTINGS("Ajustes", TgIcon.SETTINGS),
}

@Composable
fun AppScaffold() {
    val vm: DashboardViewModel = viewModel()
    var tab by rememberSaveable { mutableStateOf(Tab.PANEL) }
    var driving by rememberSaveable { mutableStateOf(false) }

    if (driving) {
        val state by vm.state.collectAsStateWithLifecycle()
        val settings by vm.settings.collectAsStateWithLifecycle()
        BackHandler { driving = false }
        DrivingModeScreen(state, settings.thermal) { driving = false }
        return
    }

    val content: @Composable (Modifier) -> Unit = { m ->
        Crossfade(tab, m, animationSpec = tween(260), label = "tab") { t ->
            Box(Modifier.fillMaxSize()) {
                when (t) {
                    Tab.PANEL -> DashboardScreen(vm, onOpenConnection = { tab = Tab.CONNECTION }, onDrivingMode = { driving = true })
                    Tab.CONNECTION -> ConnectionScreen(vm, onStarted = { tab = Tab.PANEL })
                    Tab.HISTORY -> HistoryScreen()
                    Tab.DIAGNOSTICS -> DiagnosticsScreen()
                    Tab.SETTINGS -> SettingsScreen(vm)
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().tgCanvas()) {
        if (maxWidth > maxHeight && maxWidth >= 600.dp) {
            // Horizontal (soporte en el carro): riel de navegacion a la izquierda.
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                NavRail(tab) { tab = it }
                content(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                content(Modifier.weight(1f).fillMaxWidth())
                NavDock(tab) { tab = it }
            }
        }
    }
}

/** Dock flotante oscuro con iconos de linea; el elegido lleva una linea carmesi. */
@Composable
private fun NavDock(selected: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(68.dp).glass(RoundedCornerShape(28.dp)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { t -> NavItem(t, t == selected, Modifier.weight(1f).fillMaxHeight(), vertical = false) { onSelect(t) } }
    }
}

@Composable
private fun NavRail(selected: Tab, onSelect: (Tab) -> Unit) {
    Column(
        Modifier.fillMaxHeight().width(92.dp).padding(start = 8.dp, top = 8.dp, bottom = 8.dp).glass(RoundedCornerShape(28.dp)).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThermoGuardLogo(size = 28.dp)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.SpaceEvenly) {
            Tab.entries.forEach { t -> NavItem(t, t == selected, Modifier.width(84.dp).height(60.dp), vertical = true) { onSelect(t) } }
        }
    }
}

@Composable
private fun NavItem(t: Tab, selected: Boolean, modifier: Modifier, vertical: Boolean, onClick: () -> Unit) {
    val fg by animateColorAsState(if (selected) TgText else TgTextSecondary, tween(220), label = "navFg")
    val bar by animateColorAsState(if (selected) TgCrimsonBright else Color.Transparent, tween(220), label = "navBar")
    Box(
        modifier.selectable(selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // Indicador: linea carmesi arriba en el dock, a la izquierda en el riel.
        Box(
            if (vertical) Modifier.align(Alignment.CenterStart).width(3.dp).height(26.dp).background(bar, RoundedCornerShape(2.dp))
            else Modifier.align(Alignment.TopCenter).padding(top = 4.dp).width(26.dp).height(3.dp).background(bar, RoundedCornerShape(2.dp)),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LineIcon(t.icon, color = fg, size = 24.dp)
            Spacer(Modifier.height(4.dp))
            Text(t.label, color = fg, fontSize = 10.sp, maxLines = 1, letterSpacing = 0.3.sp)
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
