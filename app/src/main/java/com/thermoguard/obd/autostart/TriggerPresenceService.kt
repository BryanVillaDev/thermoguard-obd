package com.thermoguard.obd.autostart

import android.companion.CompanionDeviceService
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Android 12+: el sistema enlaza este servicio cuando el dispositivo asociado se conecta por Bluetooth
 * clasico y sube la prioridad del proceso mientras siga presente. Es un segundo camino de despertar,
 * util si One UI deja de entregar broadcasts a la app.
 *
 * Se sobrescriben las variantes con direccion (API 31): en API 33+ la implementacion por defecto de
 * onDeviceAppeared(AssociationInfo) las llama para asociaciones no autogestionadas.
 */
@RequiresApi(Build.VERSION_CODES.S)
class TriggerPresenceService : CompanionDeviceService() {
    // Sin cancelar en onDestroy: el sistema desenlaza justo al desconectarse y el registro debe terminar.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Deprecated("API 33+ la llama desde onDeviceAppeared(AssociationInfo)")
    override fun onDeviceAppeared(address: String) {
        scope.launch { AutoStartController.onTriggerConnected(applicationContext, address) }
    }

    @Deprecated("API 33+ la llama desde onDeviceDisappeared(AssociationInfo)")
    override fun onDeviceDisappeared(address: String) {
        scope.launch { AutoStartController.onTriggerDisconnected(applicationContext, address) }
    }
}
