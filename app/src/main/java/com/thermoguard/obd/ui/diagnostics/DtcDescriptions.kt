package com.thermoguard.obd.ui.diagnostics

/** Solo codigos del sistema de refrigeracion. Desconocido -> null: nunca se inventa una descripcion. */
object DtcDescriptions {

    private val map = mapOf(
        "P0115" to "Circuito del sensor de temperatura del refrigerante (ECT)",
        "P0116" to "Sensor de temperatura del refrigerante (ECT): rango o rendimiento",
        "P0117" to "Sensor de temperatura del refrigerante (ECT): entrada baja",
        "P0118" to "Sensor de temperatura del refrigerante (ECT): entrada alta",
        "P0119" to "Sensor de temperatura del refrigerante (ECT): señal intermitente",
        "P0128" to "Termostato: temperatura del refrigerante por debajo de la de regulación",
        "P0217" to "Sobretemperatura del motor",
        "P0480" to "Circuito de control del ventilador 1",
        "P0481" to "Circuito de control del ventilador 2",
        "P0483" to "Verificación de racionalidad del ventilador",
    )

    fun describe(code: String): String? = map[code.trim().uppercase()]
}
