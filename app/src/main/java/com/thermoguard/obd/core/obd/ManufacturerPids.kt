package com.thermoguard.obd.core.obd

/**
 * Parametros de fabricante (modo 22, solo lectura). Solo se lee lo que tiene identificador y decodificacion
 * respaldados; lo demas queda como no disponible. No se inventan DID, cabeceras ni formulas.
 */
data class ManufacturerParam(
    val name: String,
    /** Comando de lectura que la app envia; null = no se lee. */
    val command: String?,
    val status: Status,
    val note: String,
    /** Fuentes consultadas para decidir el estado. */
    val sources: List<String> = emptyList(),
) {
    enum class Status(val label: String) {
        /** Se lee: el carro contesta, pero la formula no esta contrastada con un escaner. */
        READ_UNVERIFIED("Se lee, fórmula sin verificar"),
        /** Sin identificador verificado para este vehiculo: no se consulta. */
        UNAVAILABLE("No disponible"),
    }
}

object ManufacturerPids {
    const val VEHICLE = "Mazda 3 BL 2013 MZR 2.0 automático"

    private val MAZDA_ELECTRICAL_SOURCES = listOf(
        "https://www.mazda3tech.com/pcm_inspection_mzr_2_0_mzr_2_5_-1229.html (copia del manual de taller: nombres, unidades y rangos, sin DID)",
        "https://www.palmerperformance.com/support/supported_vehicles/mazda_enhanced.php (Torque Pro: solo nombres)",
        "https://gist.github.com/agronick/4d01cfe7f94dd41eeeb46f5e5dd204b8 (DID de un Mazda3 2022: ninguno de carga)",
        "https://docs.bankspower.com/bids/files/PID_2017_Mazda_3_2_DOT_5L_V_315_E.html (sin estos PID)",
    )

    val MAZDA_BL: List<ManufacturerParam> = listOf(
        ManufacturerParam(
            "Temperatura del ATF", Metric.ATF_DID_COMMAND, ManufacturerParam.Status.READ_UNVERIFIED,
            "DID 1E1C en el TCM (7E1) o la PCM (7E0). Fórmula de la comunidad Mazda/Ford, sin contrastar con FORScan.",
        ),
        ManufacturerParam(
            "Orden del electroventilador (FAN DUTY)", null, ManufacturerParam.Status.UNAVAILABLE,
            "FORScan lo muestra, pero su DID y escala para la PCM del BL no están publicados en una fuente verificable.",
        ),
        ManufacturerParam(
            "Estado solicitado del ventilador", null, ManufacturerParam.Status.UNAVAILABLE,
            "Sin identificador verificado. Diferenciar: orden de la PCM, funcionamiento físico (sin realimentación en OBD-II) e inferencia por temperatura.",
        ),
        // Investigados el 2026-12-05: el manual de taller (PCM inspection, MZR 2.0/2.5) define nombre, unidad y rango,
        // pero ninguna fuente publica el DID de modo 22, la cabecera ni la formula para la PCM del BL.
        ManufacturerParam(
            "Voltaje de salida del generador (ALTT V)", null, ManufacturerParam.Status.UNAVAILABLE,
            "El manual lo define como voltaje de salida del generador, calculado (aprox. 14 V en ralentí; distinto del voltaje en el borne). Sin DID ni fórmula verificables.",
            MAZDA_ELECTRICAL_SOURCES,
        ),
        ManufacturerParam(
            "Ciclo de trabajo del campo del generador (ALTF)", null, ManufacturerParam.Status.UNAVAILABLE,
            "El manual lo define como duty de control de la bobina de campo, en %. Torque Pro solo lista el nombre. Sin DID ni fórmula verificables.",
            MAZDA_ELECTRICAL_SOURCES,
        ),
        ManufacturerParam(
            "Voltaje de alimentación de la PCM (VPWR)", null, ManufacturerParam.Status.UNAVAILABLE,
            "El manual lo define como B+ de la PCM. Sin DID de modo 22 verificable; el equivalente estándar es el PID 0142, que ya se lee si la ECU lo anuncia.",
            MAZDA_ELECTRICAL_SOURCES,
        ),
        ManufacturerParam(
            "Solicitud del aire acondicionado", null, ManufacturerParam.Status.UNAVAILABLE,
            "Sin identificador verificado para este vehículo.",
        ),
    )
}
