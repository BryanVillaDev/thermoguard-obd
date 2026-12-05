package com.thermoguard.obd.core.obd

import com.thermoguard.obd.core.obd.lab.MazdaLabCatalog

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
        /** Candidato con fuente (OBDb): solo se consulta en el Mazda PID Lab, a pedido y estacionado. */
        LAB_CANDIDATE("Candidato del laboratorio, NO VALIDADO"),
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

    private fun lab(vararg keys: String) = keys.map { k -> MazdaLabCatalog.byKey.getValue(k).let { "${it.ecu.requestHeader} ${it.command}: ${it.source}" } }

    /**
     * Desde el laboratorio (2026-12-05), ALTT V, ALTF, FAN DUTY, los reles del ventilador, el A/C y el testigo de carga
     * tienen DID con fuente en OBDb Mazda-3, pero de otras generaciones o sin validar en este carro: son candidatos.
     */
    val MAZDA_BL: List<ManufacturerParam> = listOf(
        ManufacturerParam(
            "Temperatura del ATF", Metric.ATF_DID_COMMAND, ManufacturerParam.Status.READ_UNVERIFIED,
            "DID 1E1C en el TCM (7E1) o la PCM (7E0). Fórmula int16BE / 16, la misma de OBDb; sin contrastar con FORScan.",
            lab("TCM_1E1C", "PCM_1E1C"),
        ),
        ManufacturerParam(
            "Orden del electroventilador (FAN DUTY)", "2203B9", ManufacturerParam.Status.LAB_CANDIDATE,
            "Orden electrónica de la PCM, no RPM físicas. OBDb la define desde 2019 (BP): en el BL no se asume.",
            lab("PCM_03B9"),
        ),
        ManufacturerParam(
            "Relés del electroventilador (FAN1, FAN2, FAN3)", "221103", ManufacturerParam.Status.LAB_CANDIDATE,
            "Estado del control de los relés según la PCM. 1103 está filtrado a 2004-2009 (BK) y 0967 está en depuración en OBDb. No confirma giro físico.",
            lab("PCM_1103", "PCM_0967"),
        ),
        ManufacturerParam(
            "Voltaje de salida del generador (ALTT V)", "2216E9", ManufacturerParam.Status.LAB_CANDIDATE,
            "Calculado por la PCM (distinto del voltaje en el borne). OBDb no lo filtra por año y sus pruebas 2011 y 2012 respondieron.",
            lab("PCM_16E9") + MAZDA_ELECTRICAL_SOURCES.take(1),
        ),
        ManufacturerParam(
            "Ciclo de trabajo del campo del generador (ALTF)", "2216E8", ManufacturerParam.Status.LAB_CANDIDATE,
            "Duty de la bobina de campo, en %. OBDb no lo filtra por año y sus pruebas 2011 y 2012 respondieron.",
            lab("PCM_16E8") + MAZDA_ELECTRICAL_SOURCES.take(1),
        ),
        ManufacturerParam(
            "Voltaje de alimentación de la PCM (VPWR)", null, ManufacturerParam.Status.UNAVAILABLE,
            "El manual lo define como B+ de la PCM. Sin DID de modo 22 verificable; el equivalente estándar es el PID 0142, que ya se lee si la ECU lo anuncia.",
            MAZDA_ELECTRICAL_SOURCES,
        ),
        ManufacturerParam(
            "Interruptor de presión del A/C", "221104", ManufacturerParam.Status.LAB_CANDIDATE,
            "OBDb lo nombra interruptor de presión del refrigerante del A/C (no solicitud). Filtrado a 2004-2009 (BK).",
            lab("PCM_1104"),
        ),
        ManufacturerParam(
            "Testigo de carga del generador (CHRGLP)", "220968", ManufacturerParam.Status.LAB_CANDIDATE,
            "Filtrado a 2004-2009 (BK) en OBDb.",
            lab("PCM_0968"),
        ),
    )
}
