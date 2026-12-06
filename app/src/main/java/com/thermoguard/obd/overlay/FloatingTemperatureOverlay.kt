package com.thermoguard.obd.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import com.thermoguard.obd.MainActivity
import com.thermoguard.obd.alerts.Notifications
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.data.repository.MonitorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Indicador flotante con la temperatura. Vista dibujada a mano sobre WindowManager:
 * nunca toma el foco; suelto se arrastra y se pega al borde, y un toque abre la app;
 * fijado (modo conduccion) deja pasar todos los toques.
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

    private var view: OverlayBubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var added = false
    private var locked = false
    private var items: Set<OverlayItem> = OverlayItem.DEFAULTS

    /** Posicion: borde (izq/der) y altura. Se carga una vez de preferencias; luego manda el arrastre. */
    private var posLoaded = false
    private var rightEdge = true
    private var wantY = -1
    private var dragging = false
    private var snap: ValueAnimator? = null

    private val configCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            // Rotacion o cambio de pantalla: se recalcula el tamano y se vuelve a ajustar dentro.
            main.post {
                val v = view ?: return@post
                val p = params ?: return@post
                if (!added) return@post
                v.resize()
                place(v, p)
                relayout()
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    fun show(settings: AppSettings) {
        main.post {
            locked = settings.overlayLocked
            items = settings.overlayItems
            val v = view ?: OverlayBubbleView(ctx).also { view = it }
            v.configure(settings.overlaySize.scale, settings.overlayOpacity)
            if (!posLoaded) {
                posLoaded = true
                wantY = settings.overlayY
                rightEdge = settings.overlayX < 0 || settings.overlayX + v.widthPx() / 2 > screen().width() / 2
            }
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
                if (added) ctx.registerComponentCallbacks(configCallbacks)
            } else {
                relayout()
            }
        }
    }

    fun update(state: MonitorState) {
        val m = OverlayModel.from(state, items)
        main.post {
            val v = view ?: return@post
            val resized = v.setModel(m)
            if (resized && added) params?.let { place(v, it); relayout() }
        }
    }

    fun hide() {
        main.post {
            val v = view ?: return@post
            snap?.cancel()
            dragging = false
            if (added) detach(v)
        }
    }

    private fun detach(v: View) {
        runCatching { wm.removeViewImmediate(v) }
        runCatching { ctx.unregisterComponentCallbacks(configCallbacks) }
        added = false
    }

    private fun relayout() {
        val v = view ?: return
        val p = params ?: return
        if (!added) return
        try {
            wm.updateViewLayout(v, p)
        } catch (e: Exception) {
            // Ventana invalida (p. ej. permiso revocado): se retira para poder volver a agregarla.
            detach(v)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applyMode(v: OverlayBubbleView, p: WindowManager.LayoutParams) {
        // Siempre NOT_FOCUSABLE: nunca roba el teclado ni el foco al navegador.
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (locked) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        p.flags = flags
        // Android 12+: los toques solo atraviesan un overlay de otra app si su opacidad es <= 0.8.
        p.alpha = if (locked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            min(0.8f, ctx.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch ?: 0.8f)
        } else 1f
        v.setOnTouchListener(if (locked) null else DragListener())
        v.setOnClickListener(if (locked) null else View.OnClickListener { openApp() })
        if (locked) v.isClickable = false
    }

    private fun openApp() {
        try {
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        } catch (e: Exception) {
            // Inicio en segundo plano bloqueado por el sistema: no hay nada mas que hacer desde aqui.
        }
    }

    private fun screen(): Rect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        wm.currentWindowMetrics.bounds
    } else {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        Rect(0, 0, m.widthPixels, m.heightPixels)
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBar(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else dp(24)
    }

    private fun clampY(y: Int, h: Int): Int {
        val top = statusBar()
        // Abajo se deja margen para la barra de navegacion.
        return y.coerceIn(top, max(top, screen().height() - h - dp(56)))
    }

    private fun edgeX(w: Int, right: Boolean): Int = if (right) screen().width() - w - dp(8) else dp(8)

    private fun place(v: OverlayBubbleView, p: WindowManager.LayoutParams) {
        if (dragging || snap?.isRunning == true) return
        p.x = edgeX(v.widthPx(), rightEdge)
        p.y = clampY(if (wantY < 0) dp(56) else wantY, v.heightPx())
    }

    private fun dp(v: Int) = (v * density).roundToInt()

    private inner class DragListener : View.OnTouchListener {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = params ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snap?.cancel()
                    dragging = false
                    downRawX = e.rawX; downRawY = e.rawY; startX = p.x; startY = p.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        p.x = (startX + dx.roundToInt()).coerceIn(0, max(0, screen().width() - v.width))
                        p.y = clampY(startY + dy.roundToInt(), v.height)
                        relayout()
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) drop(v, p) else v.performClick()
                MotionEvent.ACTION_CANCEL -> if (dragging) drop(v, p)
            }
            return true
        }

        /** Se pega al borde izquierdo o derecho mas cercano con una animacion corta y se guarda. */
        private fun drop(v: View, p: WindowManager.LayoutParams) {
            dragging = false
            rightEdge = p.x + v.width / 2 > screen().width() / 2
            wantY = p.y
            val target = edgeX(v.width, rightEdge)
            val y = p.y
            snap = ValueAnimator.ofInt(p.x, target).apply {
                duration = 180
                interpolator = DecelerateInterpolator()
                addUpdateListener { p.x = it.animatedValue as Int; relayout() }
                start()
            }
            scope.launch { prefs.setOverlayPosition(target, y) }
        }
    }
}

/**
 * Dibujo del indicador en Canvas (costo bajo, se redibuja solo al cambiar). Publica para que la
 * vista previa de la tarjeta use exactamente la misma vista.
 */
class OverlayBubbleView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, context.resources.displayMetrics)
    private var scale = 1f
    private var bgAlpha = 235
    private var m = OverlayModel("--°", "Sin dato del sensor", Notifications.COLOR_GREY, null, null, false, false, emptyList())

    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tempPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    private val arrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val simPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val cellLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { letterSpacing = 0.08f; typeface = medium }
    private val cellValuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF; fontFeatureSettings = "tnum" }
    private val rect = RectF()
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val blade = Path()

    /** Giro del ventilador mini: solo con demanda, con la vista agregada y con animaciones del sistema activas. */
    private var spinAnimator: ValueAnimator? = null
    private var fanAngle = 0f
    private var lastSpinFrame = 0L

    private var mw = 0
    private var mh = 0
    private var cols = 0

    init {
        contentDescription = "Temperatura del refrigerante"
        resize()
    }

    private fun px(v: Float) = v * d * scale
    private fun tx(v: Float) = v * sp * scale
    private fun pad() = px(12f)
    private fun accentW() = if (m.critical) 0f else px(5f)
    private fun cellW() = px(48f)
    private fun gap() = px(8f)
    private fun cellH() = cellLabelPaint.textSize + px(3f) + cellValuePaint.textSize * TOP_K
    private fun tempH() = tempPaint.textSize * TOP_K

    /** Devuelve true si cambio el tamano. */
    fun setModel(n: OverlayModel): Boolean {
        if (n == m) return false
        m = n
        contentDescription = "Refrigerante ${n.temp}" + (n.label?.let { ", $it" } ?: "") +
            n.cells.joinToString("") { ", ${it.label.lowercase()} ${it.value}" } +
            n.rows.joinToString("") { ", ${it.label.lowercase()} ${it.value}" }
        updateSpin()
        invalidate()
        return resize()
    }

    /** Tamano (escala) y opacidad del fondo 60..100 %. Devuelve true si cambio el tamano. */
    fun configure(scale: Float, opacityPct: Int): Boolean {
        bgAlpha = opacityPct.coerceIn(60, 100) * 255 / 100
        invalidate()
        if (scale == this.scale) return false
        this.scale = scale
        return resize()
    }

    fun widthPx() = mw
    fun heightPx() = mh

    /** Recalcula el tamano segun modelo, escala y ancho de pantalla; true si cambio. */
    fun resize(): Boolean {
        tempPaint.typeface = if (m.critical) medium else light
        tempPaint.textSize = tx(if (m.critical) 36f else 30f)
        arrowPaint.textSize = tx(if (m.critical) 22f else 18f)
        labelPaint.textSize = tx(if (m.critical) 12f else 11f)
        simPaint.textSize = tx(9f)
        cellLabelPaint.textSize = tx(8.5f)
        cellValuePaint.textSize = tx(15f)

        val maxW = resources.displayMetrics.widthPixels * 0.45f
        val pad = pad()
        var topW = tempPaint.measureText(m.temp)
        if (m.trend != null) topW += px(4f) + arrowPaint.measureText("↑")
        var badges = 0f
        if (m.sim) badges += simPaint.measureText("SIM") + px(6f)
        if (m.dotColor != null) badges += px(8f)
        if (badges > 0) topW += px(8f) + badges
        val labelW = m.label?.let { min(labelPaint.measureText(it), px(150f)) } ?: 0f
        val n = m.cells.size
        val fit = ((maxW - 2 * pad - accentW() + gap()) / (cellW() + gap())).toInt().coerceAtLeast(1)
        cols = if (n == 0) 0 else min(min(n, 3), fit)
        val rows = if (n == 0) 0 else (n + cols - 1) / cols
        val cellsW = if (cols == 0) 0f else cols * cellW() + (cols - 1) * gap()
        val rowsW = m.rows.maxOfOrNull { r -> rowH() + px(6f) + cellValuePaint.measureText(r.value) + px(6f) + cellLabelPaint.measureText(r.label) } ?: 0f
        val contentW = maxOf(topW, labelW, cellsW, rowsW, px(72f))
        val w = min(contentW + 2 * pad + accentW(), maxW)
        var h = pad + tempH() + pad
        if (m.label != null) h += px(7f) + labelPaint.textSize
        if (rows > 0) h += px(10f) + rows * cellH() + (rows - 1) * px(6f)
        if (m.rows.isNotEmpty()) h += m.rows.size * (px(8f) + rowH())

        val nw = w.roundToInt()
        val nh = h.roundToInt()
        val changed = nw != mw || nh != mh
        mw = nw; mh = nh
        if (changed) requestLayout()
        return changed
    }

    private fun spin(): Float = m.rows.maxOfOrNull { it.spin } ?: 0f

    private fun updateSpin() {
        val run = spin() > 0f && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()
        if (!run) { spinAnimator?.cancel(); spinAnimator = null; return }
        if (spinAnimator != null) return
        lastSpinFrame = SystemClock.uptimeMillis()
        spinAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val now = SystemClock.uptimeMillis()
                fanAngle = (fanAngle + spin() * MAX_DEG_PER_SEC * (now - lastSpinFrame) / 1000f) % 360f
                lastSpinFrame = now
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSpin()
    }

    override fun onDetachedFromWindow() {
        spinAnimator?.cancel()
        spinAnimator = null
        super.onDetachedFromWindow()
    }

    private fun rowH() = px(18f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(mw, mh)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = pad()
        val stroke = if (m.critical) 3 * d else 1 * d
        val radius = 18 * d * scale
        rect.set(stroke / 2, stroke / 2, w - stroke / 2, h - stroke / 2)

        // Fondo de vidrio oscuro; en critico rojo pleno para que se note de reojo.
        bg.color = if (m.critical) Notifications.COLOR_RED else BG
        if (!m.critical) bg.alpha = bgAlpha
        canvas.drawRoundRect(rect, radius, radius, bg)
        if (m.critical) {
            // Borde blanco pulsante (~1 Hz) mientras dure el critico.
            border.color = Color.WHITE
            val phase = (SystemClock.uptimeMillis() % 1000) / 1000.0
            border.alpha = (140 + 115 * sin(phase * 2 * Math.PI)).roundToInt().coerceIn(40, 255)
        } else {
            border.color = HAIRLINE
        }
        border.strokeWidth = stroke
        canvas.drawRoundRect(rect, radius, radius, border)

        // Barra de acento con el color de severidad (gris si el dato no es fiable).
        if (!m.critical) {
            accentPaint.color = m.color
            val ax = px(8f)
            canvas.drawRoundRect(ax, pad, ax + px(3f), h - pad, px(1.5f), px(1.5f), accentPaint)
        }
        val x0 = pad + accentW()

        val fg = if (m.critical) TEXT else m.color
        tempPaint.color = fg
        val tempBase = pad + tempH()
        canvas.drawText(m.temp, x0, tempBase, tempPaint)
        m.trend?.let {
            arrowPaint.color = fg
            val arrow = when (it) { 1 -> "↑"; -1 -> "↓"; else -> "→" }
            canvas.drawText(arrow, x0 + tempPaint.measureText(m.temp) + px(4f), tempBase, arrowPaint)
        }

        var right = w - pad
        m.dotColor?.let {
            val r = px(4f)
            dot.color = it
            canvas.drawCircle(right - r, pad + r, r, dot)
            right -= 2 * r + px(6f)
        }
        if (m.sim) {
            simPaint.color = if (m.critical) TEXT else Notifications.COLOR_YELLOW
            canvas.drawText("SIM", right - simPaint.measureText("SIM"), pad + simPaint.textSize * TOP_K, simPaint)
        }

        var y = tempBase
        m.label?.let { text ->
            labelPaint.color = if (m.critical) TEXT else SECONDARY
            y += px(7f) + labelPaint.textSize
            val label = TextUtils.ellipsize(text, labelPaint, (w - pad - x0).coerceAtLeast(0f), TextUtils.TruncateAt.END)
            canvas.drawText(label, 0, label.length, x0, y - labelPaint.textSize * 0.2f, labelPaint)
        }

        if (cols > 0) {
            cellLabelPaint.color = if (m.critical) TEXT_DIM else SECONDARY
            cellValuePaint.color = TEXT
            val top = y + px(10f)
            m.cells.forEachIndexed { i, c ->
                val cx = x0 + (i % cols) * (cellW() + gap())
                val cy = top + (i / cols) * (cellH() + px(6f))
                canvas.drawText(c.label, cx, cy + cellLabelPaint.textSize * TOP_K, cellLabelPaint)
                canvas.drawText(c.value, cx, cy + cellH(), cellValuePaint)
            }
            val rowsN = (m.cells.size + cols - 1) / cols
            y = top + rowsN * cellH() + (rowsN - 1) * px(6f)
        }

        // Filas experimentales: icono, valor y etiqueta corta (mismo estilo que las celdas).
        for (r in m.rows) {
            val top = y + px(8f)
            val cy = top + rowH() / 2
            val cx = x0 + rowH() / 2
            val color = if (m.critical) TEXT else r.color
            when (r.glyph) {
                OverlayGlyph.FAN -> drawFan(canvas, cx, cy, rowH() / 2, color, r.dashed)
                OverlayGlyph.SNOW -> drawSnow(canvas, cx, cy, rowH() / 2, color)
            }
            cellValuePaint.color = color
            val vx = x0 + rowH() + px(6f)
            canvas.drawText(r.value, vx, cy + cellValuePaint.textSize * TOP_K / 2, cellValuePaint)
            cellLabelPaint.color = if (m.critical) TEXT_DIM else SECONDARY
            canvas.drawText(r.label, vx + cellValuePaint.measureText(r.value) + px(6f), cy + cellLabelPaint.textSize * TOP_K / 2, cellLabelPaint)
            y = top + rowH()
        }
        cellValuePaint.color = TEXT

        if (m.critical) postInvalidateDelayed(50)
    }

    /** Aro fino (punteado si es desconocido) y 5 aspas giradas [fanAngle] grados. */
    private fun drawFan(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, dashed: Boolean) {
        glyphStroke.color = color
        glyphStroke.strokeWidth = d * scale
        glyphStroke.pathEffect = if (dashed) DashPathEffect(floatArrayOf(2 * d * scale, 2 * d * scale), 0f) else null
        canvas.drawCircle(cx, cy, r - glyphStroke.strokeWidth, glyphStroke)
        glyphPaint.color = color
        canvas.save()
        canvas.rotate(fanAngle, cx, cy)
        for (i in 0 until 5) {
            canvas.save()
            canvas.rotate(i * 72f, cx, cy)
            blade.reset()
            blade.moveTo(cx, cy - r * 0.16f)
            blade.cubicTo(cx - r * 0.34f, cy - r * 0.30f, cx - r * 0.26f, cy - r * 0.70f, cx + r * 0.02f, cy - r * 0.74f)
            blade.cubicTo(cx + r * 0.20f, cy - r * 0.60f, cx + r * 0.16f, cy - r * 0.30f, cx + r * 0.08f, cy - r * 0.14f)
            blade.close()
            canvas.drawPath(blade, glyphPaint)
            canvas.restore()
        }
        canvas.restore()
        canvas.drawCircle(cx, cy, r * 0.16f, glyphPaint)
    }

    private fun drawSnow(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        glyphStroke.color = color
        glyphStroke.strokeWidth = 1.4f * d * scale
        glyphStroke.pathEffect = null
        for (i in 0 until 3) {
            val a = Math.toRadians(i * 60.0 + 90.0)
            val dx = (kotlin.math.cos(a) * r * 0.85).toFloat()
            val dy = (kotlin.math.sin(a) * r * 0.85).toFloat()
            canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, glyphStroke)
        }
    }

    private companion object {
        /** Velocidad maxima del ventilador mini (100 % de demanda): dos vueltas por segundo, como la tarjeta. */
        const val MAX_DEG_PER_SEC = 720f
        /** Altura aproximada de las cifras respecto al tamano de letra. */
        const val TOP_K = 0.74f
        val BG = 0xFF0B0D10.toInt()
        val HAIRLINE = 0xFF2A2F36.toInt()
        val SECONDARY = 0xFF98A2B3.toInt()
        val TEXT = 0xFFF8FAFC.toInt()
        val TEXT_DIM = 0xCCF8FAFC.toInt()
    }
}
