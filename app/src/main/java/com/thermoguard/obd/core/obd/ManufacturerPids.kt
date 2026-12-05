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
        ManufacturerParam(
            "Solicitud del aire acondicionado", null, ManufacturerParam.Status.UNAVAILABLE,
            "Sin identificador verificado para este vehículo.",
        ),
    )
}
