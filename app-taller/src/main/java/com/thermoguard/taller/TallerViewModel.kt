package com.thermoguard.taller

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thermoguard.obd.core.bluetooth.BluetoothObdTransport
import com.thermoguard.obd.core.obd.DemoVehicleTransport
import com.thermoguard.obd.core.obd.DiagnosticScanner
import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.ElmError
import com.thermoguard.obd.core.obd.ObdTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** Adaptador elegido: uno emparejado o el vehiculo de demostracion. */
data class Adapter(val address: String?, val name: String) {
    val isDemo get() = address == null

    companion object {
        val DEMO = Adapter(null, "Vehículo de demostración")
    }
}

enum class ScanKind { BEFORE, AFTER }

data class UiState(
    val orders: List<WorkOrder> = emptyList(),
    val openOrderId: String? = null,
    val editingNew: Boolean = false,
    val adapter: Adapter = Adapter.DEMO,
    val scanning: ScanKind? = null,
    val step: String = "",
    val error: String? = null,
) {
    val openOrder get() = orders.firstOrNull { it.id == openOrderId }
}

class TallerViewModel(app: Application) : AndroidViewModel(app) {

    private val store = OrderStore(File(app.filesDir, "orders"))
    private val prefs = app.getSharedPreferences("taller", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var scanJob: Job? = null
    /** Una sola instancia: el vehiculo de demostracion recuerda que ya hubo escaneo previo. */
    private val demo by lazy { DemoVehicleTransport(latencyMs = 60) }

    init {
        val address = prefs.getString("adapter_address", null)
        val adapter = if (address == null) Adapter.DEMO else Adapter(address, prefs.getString("adapter_name", null) ?: address)
        _state.update { it.copy(adapter = adapter) }
        reload()
    }

    private fun reload() {
        viewModelScope.launch {
            val orders = withContext(Dispatchers.IO) { store.all() }
            _state.update { it.copy(orders = orders) }
        }
    }

    fun newOrder() = _state.update { it.copy(editingNew = true, openOrderId = null, error = null) }

    fun open(id: String?) = _state.update { it.copy(openOrderId = id, editingNew = false, error = null) }

    fun createOrder(number: String, technician: String, complaint: String, km: String, plate: String) {
        val o = WorkOrder(UUID.randomUUID().toString(), System.currentTimeMillis(), number.trim(), technician.trim(),
            complaint.trim(), km.trim(), plate.trim().uppercase())
        persist(o)
        _state.update { it.copy(editingNew = false, openOrderId = o.id) }
    }

    fun updateVin(id: String, vin: String) {
        val o = _state.value.orders.firstOrNull { it.id == id } ?: return
        persist(o.copy(vin = vin.trim().uppercase()))
    }

    fun deleteOrder(id: String) {
        viewModelScope.launch(Dispatchers.IO) { store.delete(id) }
        _state.update { s -> s.copy(orders = s.orders.filterNot { it.id == id }, openOrderId = null) }
    }

    fun selectAdapter(a: Adapter) {
        prefs.edit().putString("adapter_address", a.address).putString("adapter_name", a.name).apply()
        _state.update { it.copy(adapter = a) }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    /** Conecta, inicializa y escanea. El escaneo dura segundos: corre en la pantalla, sin servicio. */
    fun scan(kind: ScanKind) {
        val order = _state.value.openOrder ?: return
        if (scanJob?.isActive == true) return
        val adapter = _state.value.adapter
        scanJob = viewModelScope.launch {
            _state.update { it.copy(scanning = kind, step = "Conectando con ${adapter.name}", error = null) }
            val transport: ObdTransport =
                if (adapter.isDemo) demo else BluetoothObdTransport(getApplication(), adapter.address!!)
            try {
                val result = withContext(Dispatchers.IO) {
                    transport.open()
                    val c = Elm327Client(transport)
                    step("Inicializando el adaptador")
                    val init = c.initialize()
                    if (!init.ecuResponded) {
                        throw IOException(when (init.error) {
                            ElmError.UNABLE_TO_CONNECT, ElmError.NO_DATA, null -> "La ECU no respondió. ¿Contacto en ON o motor encendido?"
                            else -> "La ECU no respondió (${init.error})."
                        })
                    }
                    step("Detectando PID soportados")
                    val supported = c.detectSupportedPids(init.firstBitmap)
                    DiagnosticScanner(c).scan(supported) { step(it) }
                }
                val latest = _state.value.orders.firstOrNull { it.id == order.id } ?: order
                val vin = latest.vin.ifBlank { result.vin.orEmpty() }
                persist(if (kind == ScanKind.BEFORE) latest.copy(before = result, vin = vin) else latest.copy(after = result, vin = vin))
            } catch (e: IOException) {
                _state.update { it.copy(error = e.message ?: "Fallo la conexión con el adaptador") }
            } catch (e: SecurityException) {
                _state.update { it.copy(error = "Falta el permiso de Bluetooth") }
            } finally {
                transport.close()
                _state.update { it.copy(scanning = null, step = "") }
            }
        }
    }

    private fun step(s: String) = _state.update { it.copy(step = s) }

    private fun persist(o: WorkOrder) {
        _state.update { s -> s.copy(orders = (listOf(o) + s.orders.filterNot { it.id == o.id }).sortedByDescending { it.createdAt }) }
        viewModelScope.launch(Dispatchers.IO) { store.save(o) }
    }
}
