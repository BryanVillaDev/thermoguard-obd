package com.thermoguard.obd.ui.diagnostics

import com.thermoguard.obd.core.obd.DtcCatalog

/** Descripciones genericas compartidas con la app de taller. Desconocido -> null: nunca se inventa. */
object DtcDescriptions {
    fun describe(code: String): String? = DtcCatalog.describe(code)
}
