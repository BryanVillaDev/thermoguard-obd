package com.thermoguard.obd.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.overlay.OverlayItem
import com.thermoguard.obd.overlay.OverlaySize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class AppSettings(
    val lastDeviceAddress: String? = null,
    val lastDeviceName: String? = null,
    val thermal: ThermalConfig = ThermalConfig(),
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val ttsEnabled: Boolean = true,
    val warningCooldownSec: Int = 60,
    val keepScreenOn: Boolean = true,
    val overlayEnabled: Boolean = false,
    /** Posicion del overlay en px desde la esquina superior izquierda; -1 = sin guardar. */
    val overlayX: Int = -1,
    val overlayY: Int = -1,
    /** true = modo conduccion: el overlay no recibe toques. */
    val overlayLocked: Boolean = false,
    /** Datos extra del overlay; la temperatura siempre se muestra. */
    val overlayItems: Set<OverlayItem> = OverlayItem.DEFAULTS,
    val overlaySize: OverlaySize = OverlaySize.MEDIUM,
    /** Opacidad del fondo del overlay, 60..100 %. */
    val overlayOpacity: Int = 92,
    val simTimeScale: Int = 10,
)

class AppPreferences(private val context: Context) {

    private object K {
        val deviceAddress = stringPreferencesKey("device_address")
        val deviceName = stringPreferencesKey("device_name")
        val stable = doublePreferencesKey("t_stable")
        val elevated = doublePreferencesKey("t_elevated")
        val warning = doublePreferencesKey("t_warning")
        val critical = doublePreferencesKey("t_critical")
        val hysteresis = doublePreferencesKey("t_hysteresis")
        val rapidRate = doublePreferencesKey("rapid_rate")
        val rapidMinTemp = doublePreferencesKey("rapid_min_temp")
        val idleTemp = doublePreferencesKey("idle_temp")
        val sound = booleanPreferencesKey("sound")
        val vibration = booleanPreferencesKey("vibration")
        val tts = booleanPreferencesKey("tts")
        val cooldown = intPreferencesKey("cooldown_sec")
        val keepScreenOn = booleanPreferencesKey("keep_screen_on")
        val overlayEnabled = booleanPreferencesKey("overlay_enabled")
        val overlayX = intPreferencesKey("overlay_x")
        val overlayY = intPreferencesKey("overlay_y")
        val overlayLocked = booleanPreferencesKey("overlay_locked")
        val overlayItems = stringSetPreferencesKey("overlay_items")
        val overlaySize = stringPreferencesKey("overlay_size")
        val overlayOpacity = intPreferencesKey("overlay_opacity")
        val simScale = intPreferencesKey("sim_scale")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        val dt = d.thermal
        AppSettings(
            lastDeviceAddress = p[K.deviceAddress],
            lastDeviceName = p[K.deviceName],
            thermal = dt.copy(
                stableFromC = p[K.stable] ?: dt.stableFromC,
                elevatedFromC = p[K.elevated] ?: dt.elevatedFromC,
                warningFromC = p[K.warning] ?: dt.warningFromC,
                criticalFromC = p[K.critical] ?: dt.criticalFromC,
                hysteresisC = p[K.hysteresis] ?: dt.hysteresisC,
                rapidRiseRateCPerMin = p[K.rapidRate] ?: dt.rapidRiseRateCPerMin,
                rapidRiseMinTempC = p[K.rapidMinTemp] ?: dt.rapidRiseMinTempC,
                idleAnomalyTempC = p[K.idleTemp] ?: dt.idleAnomalyTempC,
            ),
            soundEnabled = p[K.sound] ?: d.soundEnabled,
            vibrationEnabled = p[K.vibration] ?: d.vibrationEnabled,
            ttsEnabled = p[K.tts] ?: d.ttsEnabled,
            warningCooldownSec = p[K.cooldown] ?: d.warningCooldownSec,
            keepScreenOn = p[K.keepScreenOn] ?: d.keepScreenOn,
            overlayEnabled = p[K.overlayEnabled] ?: d.overlayEnabled,
            overlayX = p[K.overlayX] ?: d.overlayX,
            overlayY = p[K.overlayY] ?: d.overlayY,
            overlayLocked = p[K.overlayLocked] ?: d.overlayLocked,
            overlayItems = p[K.overlayItems]?.let(OverlayItem::parse) ?: d.overlayItems,
            overlaySize = OverlaySize.entries.find { it.name == p[K.overlaySize] } ?: d.overlaySize,
            overlayOpacity = (p[K.overlayOpacity] ?: d.overlayOpacity).coerceIn(60, 100),
            simTimeScale = p[K.simScale] ?: d.simTimeScale,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setDevice(address: String, name: String?) = context.dataStore.edit {
        it[K.deviceAddress] = address
        if (name != null) it[K.deviceName] = name
    }

    suspend fun setThermal(c: ThermalConfig) = context.dataStore.edit {
        it[K.stable] = c.stableFromC
        it[K.elevated] = c.elevatedFromC
        it[K.warning] = c.warningFromC
        it[K.critical] = c.criticalFromC
        it[K.hysteresis] = c.hysteresisC
        it[K.rapidRate] = c.rapidRiseRateCPerMin
        it[K.rapidMinTemp] = c.rapidRiseMinTempC
        it[K.idleTemp] = c.idleAnomalyTempC
    }

    suspend fun setSound(v: Boolean) = context.dataStore.edit { it[K.sound] = v }
    suspend fun setVibration(v: Boolean) = context.dataStore.edit { it[K.vibration] = v }
    suspend fun setTts(v: Boolean) = context.dataStore.edit { it[K.tts] = v }
    suspend fun setCooldown(sec: Int) = context.dataStore.edit { it[K.cooldown] = sec }
    suspend fun setKeepScreenOn(v: Boolean) = context.dataStore.edit { it[K.keepScreenOn] = v }
    suspend fun setOverlayEnabled(v: Boolean) = context.dataStore.edit { it[K.overlayEnabled] = v }
    suspend fun setOverlayLocked(v: Boolean) = context.dataStore.edit { it[K.overlayLocked] = v }
    suspend fun setOverlayPosition(x: Int, y: Int) = context.dataStore.edit { it[K.overlayX] = x; it[K.overlayY] = y }
    suspend fun setOverlayItems(v: Set<OverlayItem>) = context.dataStore.edit { it[K.overlayItems] = v.map { i -> i.name }.toSet() }
    suspend fun setOverlaySize(v: OverlaySize) = context.dataStore.edit { it[K.overlaySize] = v.name }
    suspend fun setOverlayOpacity(v: Int) = context.dataStore.edit { it[K.overlayOpacity] = v.coerceIn(60, 100) }
    suspend fun setSimTimeScale(v: Int) = context.dataStore.edit { it[K.simScale] = v }

    // ---- Inicio automatico (rama auto-start). Bloque aditivo: no tocar campos de AppSettings. ----

    private object AK {
        val enabled = booleanPreferencesKey("autostart_enabled")
        val triggerAddress = stringPreferencesKey("autostart_trigger_address")
        val triggerName = stringPreferencesKey("autostart_trigger_name")
        val openDashboard = booleanPreferencesKey("autostart_open_dashboard")
        val stopOnDisconnect = booleanPreferencesKey("autostart_stop_on_disconnect")
        val disconnectedAt = longPreferencesKey("autostart_disconnected_at")
    }

    val autoStart: Flow<AutoStartSettings> = context.dataStore.data.map { p ->
        val d = AutoStartSettings()
        AutoStartSettings(
            enabled = p[AK.enabled] ?: d.enabled,
            triggerAddress = p[AK.triggerAddress],
            triggerName = p[AK.triggerName],
            openDashboard = p[AK.openDashboard] ?: d.openDashboard,
            stopOnDisconnect = p[AK.stopOnDisconnect] ?: d.stopOnDisconnect,
            obdAddress = p[K.deviceAddress],
            obdName = p[K.deviceName],
            triggerDisconnectedAt = p[AK.disconnectedAt],
        )
    }

    suspend fun currentAutoStart(): AutoStartSettings = autoStart.first()

    suspend fun setAutoStartEnabled(v: Boolean) = context.dataStore.edit { it[AK.enabled] = v }
    suspend fun setAutoStartTrigger(address: String, name: String?) = context.dataStore.edit {
        it[AK.triggerAddress] = address
        if (name != null) it[AK.triggerName] = name else it.remove(AK.triggerName)
        it.remove(AK.disconnectedAt)
    }
    suspend fun setAutoStartOpenDashboard(v: Boolean) = context.dataStore.edit { it[AK.openDashboard] = v }
    suspend fun setAutoStartStopOnDisconnect(v: Boolean) = context.dataStore.edit { it[AK.stopOnDisconnect] = v }
    /** null = el dispositivo disparador esta conectado (o nunca se vio desconectarse). */
    suspend fun setTriggerDisconnectedAt(at: Long?) = context.dataStore.edit {
        if (at != null) it[AK.disconnectedAt] = at else it.remove(AK.disconnectedAt)
    }
    // ---- Fin inicio automatico ----
    // --- Ciclos del electroventilador: picos aprendidos, solo de sesiones reales ---
    private val fanPeaksKey = stringPreferencesKey("fan_peaks")

    suspend fun fanPeaks(): List<Double> =
        context.dataStore.data.first()[fanPeaksKey]?.split(',')?.mapNotNull { it.toDoubleOrNull() }.orEmpty()

    suspend fun setFanPeaks(peaks: List<Double>) = context.dataStore.edit { it[fanPeaksKey] = peaks.joinToString(",") }

    // --- Prueba de ruta: calibracion de la inclinacion, aspas del ventilador y pagina del hub ---
    private val pitchCalibrationKey = stringPreferencesKey("pitch_calibration")
    private val fanBladesKey = intPreferencesKey("fan_blades")
    private val hubPageKey = intPreferencesKey("hub_page")

    suspend fun pitchCalibration(): String? = context.dataStore.data.first()[pitchCalibrationKey]
    suspend fun setPitchCalibration(text: String) = context.dataStore.edit { it[pitchCalibrationKey] = text }
    /** 0 = sin configurar: la firma acustica se muestra solo en Hz. */
    suspend fun fanBlades(): Int = context.dataStore.data.first()[fanBladesKey] ?: 0
    suspend fun setFanBlades(n: Int) = context.dataStore.edit { it[fanBladesKey] = n.coerceIn(0, 20) }
    suspend fun hubPage(): Int = context.dataStore.data.first()[hubPageKey] ?: 0
    suspend fun setHubPage(p: Int) = context.dataStore.edit { it[hubPageKey] = p }

    // --- DIDs experimentales que respondieron, por calibracion de la PCM (ExperimentalMemory) ---
    private val experimentalDidsKey = stringPreferencesKey("experimental_dids_by_calid")

    suspend fun experimentalDids(): String? = context.dataStore.data.first()[experimentalDidsKey]

    suspend fun setExperimentalDids(text: String) = context.dataStore.edit { it[experimentalDidsKey] = text }
}

// ---- Inicio automatico (rama auto-start) ----
data class AutoStartSettings(
    val enabled: Boolean = false,
    /** Dispositivo Bluetooth que dispara el inicio (receptor de audio del carro, manos libres). */
    val triggerAddress: String? = null,
    val triggerName: String? = null,
    val openDashboard: Boolean = true,
    val stopOnDisconnect: Boolean = true,
    /** Adaptador ELM327 a monitorizar: el mismo lastDeviceAddress de la pantalla de conexion. */
    val obdAddress: String? = null,
    val obdName: String? = null,
    val triggerDisconnectedAt: Long? = null,
)
// ---- Fin inicio automatico ----
