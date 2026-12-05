package com.thermoguard.obd.simulation

enum class SimScenario(val label: String, val description: String) {
    NORMAL_WARMUP("Calentamiento normal", "Arranque en frio desde 25 °C hasta estabilizar en ~92 °C"),
    STABLE_94("Motor estable", "Temperatura estable en 94 °C circulando"),
    TRAFFIC_JAM_115("Trancón", "Detenido en trafico, subida gradual hasta 115 °C"),
    RECOVERY("Recuperación térmica", "Desde 108 °C vuelve al rango de referencia al circular"),
    BT_DISCONNECT("Desconexión Bluetooth", "El enlace se cae tras unos segundos y vuelve"),
    ECU_NO_RESPONSE("ECU sin respuesta", "El adaptador responde pero la ECU no (UNABLE TO CONNECT / NO DATA)"),
    STALE_DATA("Datos desactualizados", "El refrigerante deja de responder mientras el resto sigue"),
    SECONDARY_UNSUPPORTED("Sensores secundarios no soportados", "Sin voltaje ECU, admision ni aceite"),
    RAPID_RISE("Incremento rápido", "Motor caliente que sube a mas de 3 °C/min"),
    SUDDEN_CRITICAL("Crítico repentino", "Lectura critica de golpe desde 94 °C"),
    FAN_CYCLING_OK("Electroventilador normal", "Ralentí detenido, ciclos de 95 a 100 °C cada 2,5 min (tiempo real, ignora la escala)"),
    FAN_FAILURE("Electroventilador sin arrancar", "Tres ciclos normales y luego sube sin bajar hasta 112 °C (tiempo real, ignora la escala)"),
}
