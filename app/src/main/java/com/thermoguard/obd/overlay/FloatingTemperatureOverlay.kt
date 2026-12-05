package com.thermoguard.obd.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.thermoguard.obd.alerts.Notifications
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.data.repository.MonitorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Burbuja flotante con la temperatura. Vista dibujada a mano sobre WindowManager:
 * nunca toma el foco y, bloqueada (modo conduccion), deja pasar todos los toques.
 * Los metodos publicos se pueden llamar desde cualquier hilo; la UI se toca solo en el principal.
 */
class FloatingTemperatureOverlay(
    context: Context,
    private val prefs: AppPreferences,
    private val scope: CoroutineScope,
) {
    private val ctx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density

    private var view: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var added = false
    private var locked = true
    /** Posicion pedida (guardada o por defecto); se ajusta a pantalla al cambiar de tamano. */
    private var wantX = -1
    private var wantY = -1

    fun show(settings: AppSettings) {
        main.post {
            locked = settings.overlayLocked
            wantX = settings.overlayX
            wantY = settings.overlayY
            val v = view ?: BubbleView(ctx).also { view = it }
            val p = params ?: WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                0,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START }.also { params = it }
            applyMode(v, p)
            place(v, p)
            if (!added) {
                added = try {
                    wm.addView(v, p); true
                } catch (e: Exception) {
                    // BadTokenException / SecurityException: permiso revocado. Se queda oculto.
                    false
                }
            } else {
                relayout()
            }
        }
    }

    fun update(state: MonitorState) {
        val m = Model.from(state)
        main.post {
            val v = view ?: return@post
            val grew = v.setModel(m)
            if (grew && added) params?.let { place(v, it); relayout() }
        }
    }

    fun hide() {
        main.post {
            val v = view ?: return@post
            if (added) runCatching { wm.removeViewImmediate(v) }
            added = false
        }
    }

    private fun relayout() {
        val v = view ?: return
        val p = params ?: return
        try {
            wm.updateViewLayout(v, p)
        } catch (e: Exception) {
            // Ventana invalida (p. ej. permiso revocado): se retira para poder volver a agregarla.
            runCatching { wm.removeViewImmediate(v) }
            added = false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applyMode(v: BubbleView, p: WindowManager.LayoutParams) {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (locked) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        p.flags = flags
        // Android 12+: los toques solo atraviesan un overlay de otra app si su opacidad es <= 0.8.
        p.alpha = if (locked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            min(0.8f, ctx.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch ?: 0.8f)
        } else 1f
        v.setOnTouchListener(if (locked) null else DragListener())
    }

    private fun place(v: BubbleView, p: WindowManager.LayoutParams) {
        val dm = ctx.resources.displayMetrics
        val w = v.widthPx()
        val h = v.heightPx()
        val margin = dp(8)
        val x = if (wantX < 0) dm.widthPixels - w - margin else wantX
        val y = if (wantY < 0) dp(56) else wantY // bajo la barra de estado
        p.x = x.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        p.y = y.coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
    }

    private fun dp(v: Int) = (v * density).roundToInt()

    private inner class DragListener : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = params ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX; downRawY = e.rawY; startX = p.x; startY = p.y
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = startX + (e.rawX - downRawX).roundToInt()
                    p.y = startY + (e.rawY - downRawY).roundToInt()
                    relayout()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dm = ctx.resources.displayMetrics
                    val w = v.width
                    val margin = dp(8)
                    // Se pega al borde izquierdo o derecho mas cercano.
                    p.x = if (p.x + w / 2 < dm.widthPixels / 2) margin else dm.widthPixels - w - margin
                    p.y = p.y.coerceIn(0, (dm.heightPixels - v.height).coerceAtLeast(0))
                    relayout()
                    wantX = p.x; wantY = p.y
                    val x = p.x
                    val y = p.y
                    scope.launch { prefs.setOverlayPosition(x, y) }
                }
            }
            return true
        }
    }

    /** Lo que se dibuja; se calcula fuera del hilo principal. */
    private data class Model(
        val temp: String,
        val label: String,
        val color: Int,
        val dotColor: Int,
        val trend: Int?,
        val sim: Boolean,
        val critical: Boolean,
    ) {
        companion object {
            fun from(s: MonitorState): Model {
                val t = s.thermal
                val c = t.currentC
                val noData = c == null || t.isStale || t.state == ThermalState.SENSOR_UNAVAILABLE || t.state == ThermalState.CONNECTION_LOST
                val label = when {
                    noData && c != null -> "Desactualizado, últ. ${c.roundToInt()}°"
                    else -> Notifications.stateLabel(t.state)
                }
                return Model(
                    temp = if (noData) "--°" else "${c!!.roundToInt()}°",
                    label = label,
                    color = Notifications.severityColor(s),
                    dotColor = when {
                        s.ecuOnline -> Notifications.COLOR_TEAL
                        s.btConnected -> Notifications.COLOR_YELLOW
                        else -> Notifications.COLOR_RED
                    },
                    trend = if (noData) null else Notifications.trendDirection(s),
                    sim = s.simulated,
                    critical = s.alert.level == AlertLevel.CRITICAL,
                )
            }
        }
    }

    private class BubbleView(context: Context) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, context.resources.displayMetrics)
        private var m = Model("--°", "Sin dato del sensor", Notifications.COLOR_GREY, Notifications.COLOR_RED, null, false, false)

        private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tempPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
        }
        private val arrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
        private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val simPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
        private val rect = RectF()

        init {
            // Lectores de pantalla: se anuncia la temperatura y el estado.
            contentDescription = "Temperatura del refrigerante"
        }

        /** Devuelve true si cambio el tamano (pasar a critico o volver). */
        fun setModel(n: Model): Boolean {
            val resized = n.critical != m.critical
            m = n
            contentDescription = "Refrigerante ${n.temp}, ${n.label}"
            if (resized) requestLayout()
            invalidate()
            return resized
        }

        private fun maxW() = resources.displayMetrics.widthPixels * 0.4f
        fun widthPx() = min(if (m.critical) 156 * d else 116 * d, maxW()).roundToInt()
        fun heightPx() = ((if (m.critical) 84 else 64) * d).roundToInt()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(widthPx(), heightPx())
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val pad = 10 * d
            val stroke = (if (m.critical) 3 else 2) * d
            val radius = 16 * d
            rect.set(stroke / 2, stroke / 2, w - stroke / 2, h - stroke / 2)

            bg.color = if (m.critical) Notifications.COLOR_RED else BG
            canvas.drawRoundRect(rect, radius, radius, bg)
            border.strokeWidth = stroke
            border.color = if (m.critical) Color.WHITE else m.color
            if (m.critical) {
                // Borde pulsante (~1 Hz) mientras dure el critico.
                val phase = (SystemClock.uptimeMillis() % 1000) / 1000.0
                border.alpha = (140 + 115 * sin(phase * 2 * Math.PI)).roundToInt().coerceIn(40, 255)
            }
            canvas.drawRoundRect(rect, radius, radius, border)

            val fg = if (m.critical) TEXT else m.color
            tempPaint.color = fg
            tempPaint.textSize = (if (m.critical) 36 else 28) * sp
            val tempBase = pad + tempPaint.textSize * 0.9f
            canvas.drawText(m.temp, pad, tempBase, tempPaint)

            m.trend?.let {
                arrowPaint.color = fg
                arrowPaint.textSize = (if (m.critical) 22 else 18) * sp
                val arrow = when (it) { 1 -> "↑"; -1 -> "↓"; else -> "→" }
                canvas.drawText(arrow, pad + tempPaint.measureText(m.temp) + 4 * d, tempBase, arrowPaint)
            }

            val r = 4 * d
            dot.color = m.dotColor
            canvas.drawCircle(w - pad - r, pad + r, r, dot)

            labelPaint.color = if (m.critical) TEXT else SECONDARY
            labelPaint.textSize = (if (m.critical) 12 else 11) * sp
            var labelRight = w - pad
            if (m.sim) {
                simPaint.color = if (m.critical) TEXT else Notifications.COLOR_YELLOW
                simPaint.textSize = 10 * sp
                val sw = simPaint.measureText("SIM")
                canvas.drawText("SIM", w - pad - sw, h - pad, simPaint)
                labelRight -= sw + 4 * d
            }
            val label = TextUtils.ellipsize(m.label, labelPaint, (labelRight - pad).coerceAtLeast(0f), TextUtils.TruncateAt.END)
            canvas.drawText(label, 0, label.length, pad, h - pad, labelPaint)

            if (m.critical) postInvalidateDelayed(50)
        }

        private companion object {
            val BG = Color.argb(230, 0x15, 0x1C, 0x26)
            val SECONDARY = 0xFF98A2B3.toInt()
            val TEXT = 0xFFF8FAFC.toInt()
        }
    }
}
