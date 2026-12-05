package com.thermoguard.obd.autostart

import com.thermoguard.obd.data.preferences.AutoStartSettings

/** Decisiones puras del inicio automatico, sin Android, para probarlas con JUnit. */
object AutoStartPolicy {
    /** Los receptores Bluetooth de encendedor se caen y vuelven en segundos: no cerrar el viaje por eso. */
    const val GRACE_MS = 2 * 60 * 1000L

    /** El ACL del receptor y la presencia de CDM llegan casi juntos; tambien hay reconexiones seguidas. */
    const val DEBOUNCE_MS = 60 * 1000L

    sealed interface OnConnect {
        data object Ignore : OnConnect
        /** Falta elegir el adaptador OBD: hay que abrir la app. */
        data object NeedsObd : OnConnect
        data class Start(val obdAddress: String, val obdName: String?) : OnConnect
    }

    fun isTrigger(s: AutoStartSettings, address: String?): Boolean =
        s.enabled && address != null && s.triggerAddress.equals(address, ignoreCase = true)

    fun onConnected(s: AutoStartSettings, address: String?, running: Boolean, lastStartAt: Long, now: Long): OnConnect {
        if (!isTrigger(s, address)) return OnConnect.Ignore
        if (running || now - lastStartAt in 0 until DEBOUNCE_MS) return OnConnect.Ignore
        val obd = s.obdAddress ?: return OnConnect.NeedsObd
        return OnConnect.Start(obd, s.obdName)
    }

    /** true = programar la revision al final del periodo de gracia. */
    fun onDisconnected(s: AutoStartSettings, address: String?): Boolean = isTrigger(s, address) && s.stopOnDisconnect

    /** Al vencer la gracia: solo se detiene si el disparador sigue desconectado y hay una sesion real en curso. */
    fun shouldStopAfterGrace(s: AutoStartSettings, running: Boolean, simulated: Boolean, now: Long): Boolean {
        val since = s.triggerDisconnectedAt ?: return false
        return s.enabled && s.stopOnDisconnect && running && !simulated && now - since >= GRACE_MS
    }

    private const val MAJOR_AUDIO_VIDEO = 0x0400 // BluetoothClass.Device.Major.AUDIO_VIDEO
    private val OBD_NAME = Regex("OBD|ELM|V-?LINK|VGATE", RegexOption.IGNORE_CASE)
    private val CAR_NAME = Regex("\\bBT\\b|CAR|RECEIVER|AUDIO|AUX|MUSIC|MAZDA|HANDS?-?FREE|MANOS LIBRES|RADIO", RegexOption.IGNORE_CASE)

    /** Sugerencia para el selector: receptor de audio o manos libres del carro, nunca el ELM327. */
    fun looksLikeCar(name: String?, majorClass: Int?): Boolean {
        val n = name.orEmpty()
        if (OBD_NAME.containsMatchIn(n)) return false
        return majorClass == MAJOR_AUDIO_VIDEO || CAR_NAME.containsMatchIn(n)
    }

    fun looksLikeObd(name: String?): Boolean = OBD_NAME.containsMatchIn(name.orEmpty())
}
