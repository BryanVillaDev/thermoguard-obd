package com.thermoguard.obd.ui.dashboard

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.service.MonitoringService
import com.thermoguard.obd.simulation.SimScenario
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Compartido por Panel, Conexion y Ajustes: la UI solo lee el repositorio y manda intents al servicio. */
class DashboardViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = AppPreferences(app)

    val state: StateFlow<MonitorState> = MonitorRepository.state
    val settings: StateFlow<AppSettings> = prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    fun send(action: String) = MonitoringService.send(getApplication(), action)
    fun acknowledge() = send(MonitoringService.ACTION_ACK)
    fun stop() = send(MonitoringService.ACTION_STOP)

    /** Solo desde un toque explicito del usuario con la Activity visible. */
    fun connectReal(address: String, name: String?) {
        viewModelScope.launch {
            prefs.setDevice(address, name)
            MonitoringService.startReal(getApplication(), address, name)
        }
    }

    /** Solo desde un toque explicito del usuario. Nunca como respaldo automatico de la conexion real. */
    fun startSimulation(scenario: SimScenario) = MonitoringService.startSimulation(getApplication(), scenario)

    fun updatePrefs(block: suspend AppPreferences.() -> Unit) {
        viewModelScope.launch { prefs.block() }
    }

    /** Cambia una preferencia del overlay y pide al servicio que lo resincronice. */
    fun updateOverlay(block: suspend AppPreferences.() -> Unit) {
        viewModelScope.launch {
            prefs.block()
            send(MonitoringService.ACTION_SYNC_OVERLAY)
        }
    }

    fun setOverlayEnabled(v: Boolean) = updateOverlay { this.setOverlayEnabled(v) }
}
