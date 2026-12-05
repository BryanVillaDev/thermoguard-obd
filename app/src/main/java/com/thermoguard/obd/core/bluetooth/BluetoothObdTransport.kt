package com.thermoguard.obd.core.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.thermoguard.obd.core.obd.ObdTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/** Bluetooth Classic SPP (RFCOMM) hacia un ELM327 ya emparejado. */
@SuppressLint("MissingPermission") // El servicio solo arranca en modo real con BLUETOOTH_CONNECT concedido.
class BluetoothObdTransport(
    private val context: Context,
    private val address: String,
) : ObdTransport {

    override val isSimulated = false

    private var socket: BluetoothSocket? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    override suspend fun open() = withContext(Dispatchers.IO) {
        val adapter = adapter() ?: throw IOException("Bluetooth no disponible")
        if (!adapter.isEnabled) throw IOException("Bluetooth apagado")
        val device = adapter.getRemoteDevice(address)
        adapter.cancelDiscovery()
        val s = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        } catch (e: IOException) {
            // Algunos clones ELM327 solo aceptan el socket inseguro.
            device.createInsecureRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        }
        socket = s
        ioScope.launch {
            val buf = ByteArray(1024)
            try {
                val input = s.inputStream
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) throw IOException("Fin del flujo Bluetooth")
                    if (n > 0) incoming.send(buf.copyOf(n))
                }
            } catch (e: Exception) {
                incoming.close(if (e is IOException) e else IOException(e))
            }
        }
        Unit
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val s = socket ?: throw IOException("Socket cerrado")
        s.outputStream.write(data)
        s.outputStream.flush()
    }

    override suspend fun read(timeoutMs: Long): ByteArray {
        if (socket == null) throw IOException("Socket cerrado")
        val result = withTimeoutOrNull(timeoutMs) { incoming.receiveCatching() } ?: return ByteArray(0)
        return result.getOrNull() ?: throw (result.exceptionOrNull() as? IOException ?: IOException("Conexion Bluetooth perdida"))
    }

    override fun close() {
        try { socket?.close() } catch (_: IOException) {}
        socket = null
        ioScope.cancel()
    }

    private fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        /** Dispositivos ya emparejados (no hace descubrimiento, no requiere BLUETOOTH_SCAN). */
        @SuppressLint("MissingPermission")
        fun bondedDevices(context: Context): List<BluetoothDevice> {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return emptyList()
            return try { adapter.bondedDevices?.toList().orEmpty() } catch (_: SecurityException) { emptyList() }
        }
    }
}
