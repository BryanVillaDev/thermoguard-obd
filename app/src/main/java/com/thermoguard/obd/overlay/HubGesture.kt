package com.thermoguard.obd.overlay

import kotlin.math.abs

/**
 * Gestos del hub flotante, sin Android para poder probarlos: arrastrar desde la cabecera mueve el hub;
 * sobre el contenido, un deslizamiento horizontal cambia de pagina y un toque es un toque. Un movimiento
 * vertical sobre el contenido no hace nada (no se mueve el hub sin querer al apuntar a un boton).
 */
class HubGesture(private val slopPx: Float, private val swipePx: Float) {

    enum class Kind { NONE, DRAG, SWIPE }
    sealed interface Result {
        data object None : Result
        data class Tap(val x: Float, val y: Float) : Result
        /** -1 pagina anterior, +1 siguiente. */
        data class Page(val delta: Int) : Result
        data object DragEnd : Result
    }

    private var downX = 0f
    private var downY = 0f
    private var inHeader = false
    var kind = Kind.NONE
        private set

    fun down(x: Float, y: Float, headerBottom: Float) {
        downX = x; downY = y
        inHeader = y <= headerBottom
        kind = Kind.NONE
    }

    /** Devuelve true si el movimiento debe mover el hub (arrastre desde la cabecera). */
    fun move(x: Float, y: Float): Boolean {
        val dx = x - downX
        val dy = y - downY
        if (kind == Kind.NONE && (abs(dx) > slopPx || abs(dy) > slopPx)) {
            kind = when {
                inHeader -> Kind.DRAG
                abs(dx) > abs(dy) -> Kind.SWIPE
                else -> Kind.NONE.also { downX = Float.NaN } // vertical en el contenido: se descarta el gesto
            }
        }
        return kind == Kind.DRAG
    }

    fun up(x: Float, y: Float): Result {
        if (downX.isNaN()) return Result.None
        return when (kind) {
            Kind.DRAG -> Result.DragEnd
            Kind.SWIPE -> (x - downX).let { dx -> if (abs(dx) >= swipePx) Result.Page(if (dx < 0) 1 else -1) else Result.None }
            Kind.NONE -> Result.Tap(x, y)
        }
    }
}
