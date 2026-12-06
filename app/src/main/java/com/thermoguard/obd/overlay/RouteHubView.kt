package com.thermoguard.obd.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import com.thermoguard.obd.alerts.Notifications
import com.thermoguard.obd.core.route.RouteMarks
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.data.repository.MonitorState
import kotlin.math.roundToInt

/** Botones de la pagina 2 del hub: solo lo que se puede tocar sin mirar. */
enum class HubAction(val label: String) {
    AC("A/C"), GEAR("Caja"), FAN_SPINNING("Ventilador gira"), FAN_STILL("Ventilador quieto"), TEMP_LIGHT("Testigo"), VOICE_NOTE("Nota por voz")
}

data class RouteHubModel(
    val ect: String,
    val ectColor: Int,
    val demand: String,
    val ac: String?,
    val gear: String?,
    /** ECT >= 100 °C: la alarma se ve tambien en esta pagina. */
    val alarm: Boolean,
) {
    companion object {
        fun from(s: MonitorState): RouteHubModel {
            val t = s.thermal
            val c = t.currentC?.takeIf { !t.isStale }
            val now = s.now
            val fan = s.experimental.fanPct?.takeIf { s.experimental.fanAt?.let { now - it <= 10_000 } == true }
            return RouteHubModel(
                ect = c?.let { "${it.roundToInt()}°" } ?: "--°",
                ectColor = Notifications.severityColor(s),
                demand = "Vent " + (fan?.let { "${it.roundToInt()} %" } ?: "--"),
                ac = s.route.ac, gear = s.route.gear,
                alarm = (c ?: 0.0) >= ALARM_C || t.state == ThermalState.CRITICAL,
            )
        }
        const val ALARM_C = 100.0
    }
}

/** Pagina 2 dibujada a mano, como la burbuja: cabecera (ECT y demanda) y 6 botones de 64 dp en dos columnas. */
class RouteHubView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density
    private var m = RouteHubModel("--°", Notifications.COLOR_GREY, "Vent --", null, null, false)
    private var flash: String? = null
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val btn = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = 34 * d; fontFeatureSettings = "tnum" }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 17 * d; color = TEXT }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 17 * d; typeface = Typeface.DEFAULT_BOLD; color = TEXT; textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val buttons = HubAction.entries.associateWith { RectF() }

    private fun pad() = 10 * d
    fun headerPx() = pad() + 52 * d
    fun widthPx() = (2 * 132 * d + 3 * pad()).roundToInt()
    fun heightPx() = (headerPx() + 3 * BTN_DP * d + 3 * pad()).roundToInt()

    init { contentDescription = "Prueba de ruta" }

    fun setModel(n: RouteHubModel) { if (n != m) { m = n; invalidate() } }

    fun showFlash(text: String?) { flash = text; invalidate() }

    /** Boton bajo el punto (coordenadas de esta vista), o null. */
    fun hit(x: Float, y: Float): HubAction? = buttons.entries.firstOrNull { it.value.contains(x, y) }?.key

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(widthPx(), heightPx())

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val p = pad()
        rect.set(0f, 0f, w, h)
        bg.color = if (m.alarm) Notifications.COLOR_RED else BG
        canvas.drawRoundRect(rect, 18 * d, 18 * d, bg)

        big.color = if (m.alarm) TEXT else m.ectColor
        canvas.drawText(m.ect, p + 4 * d, p + 38 * d, big)
        small.color = TEXT
        val right = flash ?: (if (m.alarm) "ALERTA ${m.ect}" else m.demand)
        val ell = TextUtils.ellipsize(right, small, w - p * 2 - big.measureText(m.ect) - 16 * d, TextUtils.TruncateAt.END)
        canvas.drawText(ell, 0, ell.length, w - p - small.measureText(ell, 0, ell.length), p + 34 * d, small)

        val bw = (w - 3 * p) / 2
        val bh = BTN_DP * d
        HubAction.entries.forEachIndexed { i, a ->
            val x = p + (i % 2) * (bw + p)
            val y = headerPx() + p + (i / 2) * (bh + p)
            val r = buttons.getValue(a).apply { set(x, y, x + bw, y + bh) }
            val on = (a == HubAction.AC && m.ac == RouteMarks.ON)
            btn.color = if (on) TEAL else BTN
            canvas.drawRoundRect(r, 14 * d, 14 * d, btn)
            border.color = HAIRLINE
            canvas.drawRoundRect(r, 14 * d, 14 * d, border)
            val text = when (a) {
                HubAction.AC -> "A/C " + when (m.ac) { RouteMarks.ON -> "ON"; RouteMarks.OFF -> "OFF"; else -> "?" }
                HubAction.GEAR -> "Caja " + (m.gear ?: "?")
                else -> a.label
            }
            label.color = if (on) BG else TEXT
            canvas.drawText(text, r.centerX(), r.centerY() + label.textSize * 0.35f, label)
        }
    }

    private companion object {
        const val BTN_DP = 64f
        val BG = 0xFF0B0D10.toInt()
        val BTN = 0xFF1B2028.toInt()
        val TEAL = 0xFF2DD4BF.toInt()
        val HAIRLINE = 0xFF2A2F36.toInt()
        val TEXT = Color.WHITE
    }
}

/** Indicador de pagina: dos puntos bajo el hub. */
class PageDotsView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var page = 0
        set(v) { field = v; invalidate() }
    var pages = 2

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast((40 * d).toInt()), (14 * d).toInt())

    override fun onDraw(canvas: Canvas) {
        val r = 3.5f * d
        val gap = 12 * d
        val x0 = width / 2f - (pages - 1) * gap / 2
        for (i in 0 until pages) {
            paint.color = if (i == page) Color.WHITE else 0x88FFFFFF.toInt()
            canvas.drawCircle(x0 + i * gap, height / 2f, if (i == page) r else r * 0.75f, paint)
        }
    }
}
