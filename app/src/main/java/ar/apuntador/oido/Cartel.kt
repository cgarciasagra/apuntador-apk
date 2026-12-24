package ar.apuntador.oido

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ar.apuntador.oido.Dictador.Fase
import kotlin.math.abs

/** El guion en una franja junto a la lente frontal, encima de la cámara. No sale en el video: la cámara graba el sensor, no la pantalla. */
class Cartel(private val ctx: Context, private val tipo: Int) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var caja: LinearLayout? = null; private var caja0: LinearLayout? = null
    private lateinit var p: WindowManager.LayoutParams
    private lateinit var rollo: ScrollView; private lateinit var texto: TextView; private lateinit var pausa: TextView; private lateinit var nota: TextView; private lateinit var chico: TextView
    private var inicios = IntArray(0); private var span: SpannableString? = null; private var renglon = -1; private var pintado = -1
    private val gris = ForegroundColorSpan(Color.parseColor("#66707C")); private val luego = ForegroundColorSpan(Color.parseColor("#C3CCD6"))
    private var encogido = false

    private val completa get() = Dictador.completa
    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).toInt()
    private fun boton(t: String, alTocar: () -> Unit) = TextView(ctx).apply {
        text = t; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER; minHeight = dp(44); minWidth = dp(44); setPadding(dp(9), 0, dp(9), 0); setOnClickListener { alTocar() }
    }
    private val giro = object : ComponentCallbacks {
        override fun onConfigurationChanged(c: Configuration) { caja?.postDelayed({ if (caja != null) { ubicar(); wm.updateViewLayout(caja, p); renglon = -1; seguir() } }, 250) }
        @Deprecated("") override fun onLowMemory() {}
    }

    fun mostrar() {
        if (caja != null) { ocultar() }
        encogido = false; renglon = -1; pintado = -1
        val c = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texto = TextView(ctx).apply { textSize = if (completa) Dictador.ajuste("letraGrande", 48.0) else Dictador.ajuste("letra", 28.0); setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setLineSpacing(0f, 1.08f); setPadding(dp(12), 0, dp(12), 0) }
        rollo = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(texto) }
        nota = TextView(ctx).apply { textSize = 13f; setTextColor(Color.parseColor("#FF7A66")); setPadding(dp(12), 0, dp(12), dp(2)); visibility = View.GONE }
        val fila = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        fila.addView(boton("Va de nuevo") { Dictador.vaDeNuevo() }.apply { setTextColor(Color.parseColor("#FF7A66")); typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
        pausa = boton("Pausar") { Dictador.alternar() }; fila.addView(pausa)
        fila.addView(boton("Ocultar") { encoger(true) }); fila.addView(boton("X") { Dictador.apagar() }.apply { contentDescription = "Cerrar Punterox" })
        chico = boton("Mostrar guion") { encoger(false) }.apply { visibility = View.GONE }
        if (completa) c.addView(rollo, LinearLayout.LayoutParams(-1, 0, 1f)) else c.addView(rollo, LinearLayout.LayoutParams(-1, texto.lineHeight * Dictador.ajuste("renglones", 4.0).toInt() + dp(4))); c.addView(nota); c.addView(fila); c.addView(chico)
        p = WindowManager.LayoutParams(-2, -2, tipo, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) 3 else 1 // usar también la zona de la lente
        if (completa) { p.flags = p.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON; p.screenOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR; if (Dictador.opcion("espejo")) rollo.scaleX = -1f }
        caja0 = c; escribir(); ubicar(); arrastrar(c)
        wm.addView(c, p); caja = c; ctx.registerComponentCallbacks(giro); pintar()
    }
    fun ocultar() { caja?.let { ctx.unregisterComponentCallbacks(giro); try { wm.removeView(it) } catch (_: Exception) {} }; caja = null }

    private fun encoger(si: Boolean) {
        val c = caja ?: return; encogido = si
        for (i in 0 until c.childCount) c.getChildAt(i).visibility = if (c.getChildAt(i) === chico == si) View.VISIBLE else View.GONE
        p.width = if (si) -2 else ancho; p.height = if (completa && !si) alto else -2; wm.updateViewLayout(c, p); pintar()
    }

    // ---------- lugar: pegado a la lente ----------
    private var ancho = 0; private var alto = -2
    private fun ubicar() {
        val pantalla = ctx.getSystemService(DisplayManager::class.java).getDisplay(0); val m = DisplayMetrics(); @Suppress("DEPRECATION") pantalla.getRealMetrics(m)
        val w = m.widthPixels; val al = m.heightPixels; val vertical = al >= w
        val lente: Rect? = if (Build.VERSION.SDK_INT >= 29) pantalla.cutout?.boundingRects?.minByOrNull { it.width() * it.height() } else null
        val parte = Dictador.ajuste("ancho", 78.0) / 100
        if (completa) { // el renglón actual queda arriba, del lado donde va la lente del que filma
            ancho = w; alto = al; p.x = 0; p.y = 0; p.width = w; p.height = al; caja0?.setPadding(dp(6), maxOf(lente?.takeIf { it.top < al / 2 && vertical }?.bottom ?: 0, dp(10)), dp(6), dp(if (vertical) 44 else 8)); return
        }
        if (vertical) {
            ancho = (w * parte).toInt(); p.x = ((lente?.centerX() ?: (w / 2)) - ancho / 2).coerceIn(0, w - ancho); p.y = (lente?.takeIf { it.top < al / 2 }?.bottom ?: dp(28)) + dp(4)
        } else {
            ancho = (w * parte * 0.6).toInt(); val altura = rollo.layoutParams.height + dp(48); val derecha = lente != null && lente.centerX() > w / 2
            p.x = if (derecha) lente!!.left - ancho - dp(6) else (lente?.right ?: dp(28)) + dp(6); p.y = ((lente?.centerY() ?: (al / 2)) - altura / 2).coerceIn(0, maxOf(0, al - altura))
        }
        p.width = ancho
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun arrastrar(c: View) {
        var x0 = 0f; var y0 = 0f; var px = 0; var py = 0; var movio = false
        val t = View.OnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; px = p.x; py = p.y; movio = false }
                MotionEvent.ACTION_MOVE -> { if (abs(e.rawX - x0) + abs(e.rawY - y0) > dp(12)) movio = true; if (movio && !(completa && !encogido)) { p.x = px + (e.rawX - x0).toInt(); p.y = maxOf(0, py + (e.rawY - y0).toInt()); wm.updateViewLayout(c, p) } }
                MotionEvent.ACTION_UP -> if (!movio) { if (v === chico) encoger(false) else Dictador.mover(1) }
            }
            true
        }
        rollo.setOnTouchListener(t); chico.setOnTouchListener(t)
    }

    // ---------- texto ----------
    private val ideas get() = Dictador.opcion("ideas")
    private fun escribir() {
        val l = Dictador.lector ?: return; val b = StringBuilder(); val ls = Dictador.lineas
        inicios = IntArray(if (ideas) ls.size else l.palabras.size)
        if (ideas) ls.forEachIndexed { i, x -> inicios[i] = b.length; b.append(x.ideas).append('\n') }
        else { var ult = 0; l.palabras.forEachIndexed { i, w ->
            if (i > 0) b.append(if (w.linea != ult && Regex("[.!?…:]\\W*$").containsMatchIn(ls[ult].texto)) '\n' else ' '); ult = w.linea
            inicios[i] = b.length; b.append(ls[w.linea].texto, w.ini, w.fin) } }
        b.append("\n\n\n\n\n\n\n\n\n\n\n\n") // lugar para que el último renglón también llegue arriba
        span = SpannableString(b.toString()); texto.setText(span, TextView.BufferType.SPANNABLE)
    }
    private fun marca(l: Lector, pos: Int) = if (ideas) inicios.getOrElse(if (l.terminado) inicios.size else l.linea) { texto.text.trimEnd().length } else inicios.getOrElse(pos) { texto.text.trimEnd().length }

    /** Se llama con cada palabra oída: apaga lo dicho y sube el renglón actual junto a la lente. */
    fun seguir() {
        if (caja == null || encogido) return
        val l = Dictador.lector ?: return; val c = marca(l, l.pos); val s = texto.text as? android.text.Spannable ?: return
        if (c != pintado) {
            pintado = c; s.setSpan(gris, 0, c, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val sig = if (ideas) l.linea + 1 else l.inicio(l.linea + 1); val f = inicios.getOrElse(sig) { s.length }
            if (f < s.length) s.setSpan(luego, maxOf(f, c), s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) else s.removeSpan(luego)
        }
        val y = texto.layout ?: return texto.run { post { seguir() } }
        val r = y.getLineForOffset(c)
        if (r != renglon) { val antes = renglon; renglon = r
            if (antes < 0) rollo.scrollTo(0, y.getLineTop(r)) else ObjectAnimator.ofInt(rollo, "scrollY", y.getLineTop(r)).setDuration(260).start() }
    }
    fun pintar() {
        val c = caja ?: return; val f = Dictador.fase
        val borde = when { Dictador.aviso.isNotEmpty() -> "#FF7A66"; f == Fase.PAUSADO -> "#94A1B1"; f == Fase.TERMINADO -> "#86B8A0"; else -> "#2B3441" }
        c.background = GradientDrawable().apply { setColor(if (completa && !encogido) Color.BLACK else Color.argb((Dictador.ajuste("fondo", 80.0) * 2.55).toInt(), 0, 0, 0)); setStroke(dp(2), Color.parseColor(if (completa && borde == "#2B3441") "#000000" else borde)); cornerRadius = if (completa && !encogido) 0f else dp(10).toFloat() }
        pausa.text = if (Dictador.enMarcha) "Pausar" else if (f == Fase.TERMINADO) "Repetir" else "Seguir"
        val n = when { Dictador.aviso.isNotEmpty() -> Dictador.aviso; f == Fase.TERMINADO -> "Fin del guion"; Dictador.sordoLeyendo -> "Otra app usa el micrófono: el texto avanza solo"; else -> "" }
        nota.text = n; nota.visibility = if (n.isEmpty() || encogido) View.GONE else View.VISIBLE
        seguir()
    }
    /** Dónde quedó en la pantalla, para las pruebas. */
    fun lugar() = "${p.x},${p.y} ancho $ancho renglon $renglon"
    val visible get() = caja != null
}
