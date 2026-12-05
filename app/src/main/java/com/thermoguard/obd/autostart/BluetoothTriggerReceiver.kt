package com.thermoguard.obd.autostart

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * ACTION_ACL_CONNECTED/DISCONNECTED estan en la lista de excepciones de broadcasts implicitos, asi que
 * se pueden declarar en el manifiesto. Son broadcasts protegidos: otra app no puede falsificarlos.
 */
class BluetoothTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val address = device(intent)?.address
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (intent.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> AutoStartController.onTriggerConnected(app, address)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> AutoStartController.onTriggerDisconnected(app, address)
                }
            } finally {
                pending.finish()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun device(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
}

/** Alarma del periodo de gracia. Receptor aparte y no exportado: ninguna otra app puede dispararlo. */
class GraceAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { AutoStartController.onGraceExpired(app) } finally { pending.finish() }
        }
    }
}
